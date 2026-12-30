/*
 * Pətək — multi-agent AI test platform. https://github.com/aslan564/Petek
 * Copyright (c) 2026 Kodcraft. Author: Aslan Aslanov.
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in
 * compliance with the License. You may obtain a copy of the License at https://www.apache.org/licenses/LICENSE-2.0
 * Unless required by applicable law or agreed to in writing, software distributed under the License is
 * distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and limitations under the License.
 */

package az.petek.explorer.application

import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.HttpProbeResult
import az.petek.browser.domain.OwnNetwork
import az.petek.browser.domain.PageElement
import az.petek.browser.domain.PageHealth
import az.petek.browser.domain.PageSnapshot
import az.petek.browser.domain.RealtimeTransport
import az.petek.browser.domain.isBotCheck
import az.petek.core.ids.ArtifactId
import az.petek.core.time.HarnessTimestamp
import az.petek.explorer.domain.ActionCandidate
import az.petek.explorer.domain.ActionKind
import az.petek.explorer.domain.ExplorationEvent
import az.petek.explorer.domain.FindingKind
import az.petek.explorer.domain.FormModel
import az.petek.explorer.domain.Keywords
import az.petek.explorer.domain.LinkPolicy
import az.petek.explorer.domain.LinkVerdict
import az.petek.explorer.domain.PageAnalysis
import az.petek.explorer.domain.PageFacts
import az.petek.explorer.domain.PageHeuristics
import az.petek.explorer.domain.PageObservation
import az.petek.explorer.domain.Provenance
import az.petek.explorer.domain.RobotsRules
import az.petek.explorer.domain.ScannedDocument
import az.petek.explorer.domain.Selectors
import az.petek.explorer.domain.Severity
import az.petek.explorer.domain.SiteModelAccumulator
import az.petek.explorer.domain.SkipReason
import az.petek.explorer.domain.UrlPatterns
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.net.URI
import java.util.PriorityQueue
import kotlin.time.Duration.Companion.milliseconds

private val logger = KotlinLogging.logger {}

/**
 * One crawl of the target from one viewpoint (`anonymous` or a role), breadth-first within the budget:
 *
 * - The queue is ordered by how well a link matches the owner's instructions, then by depth, then by discovery, so
 *   matching links are opened first and the rest level by level. The target is depth 0; well-known sign-in and
 *   sign-up paths are tried at depth 1 when they answer.
 * - With a limit of the whole run ([az.petek.explorer.domain.ExplorationBudget.wholeRun]) the pass reads its share of new
 *   pages ([run]) and later what the others left ([goOn]); a page somebody read already costs nothing. Until then it stays
 *   in the part of the host the owner named, but for the ways to sign in, and leaves the rest of the site for the end.
 * - One page per URL pattern: `/tickets/t1` and `/tickets/t2` are one kind of page, visited once per viewpoint.
 * - Every address is checked with a GET first (no redirects followed): 401/403 mark the page as refused for this
 *   viewpoint, 404/410 are broken links, 5xx and other 4xx are HTTP errors; only then is the page opened.
 * - The session is a [ReadOnlyBrowserSession]: the pass can look, never act, and never leave the origin; links are
 *   also filtered by [az.petek.explorer.domain.LinkPolicy] (logout/delete-looking links, robots.txt, APIs, files).
 * - Per page: evidence, code heuristics, one LLM question, findings (slow, accessibility, leaked errors, what the
 *   browser saw go wrong: script errors and failed requests to the site, and whether it fits a phone's screen),
 *   live-update transports, then the page's links.
 */
internal class CrawlPass(
    private val context: ExplorationContext,
    private val role: String,
    private val anonymous: Boolean,
    private val session: BrowserSession,
) {
    private data class QueuedLink(
        val url: URI,
        val depth: Int,
        val score: Int,
        val order: Long,
        val guessed: Boolean,
        val inside: Boolean = true,
        val unseen: Boolean = true,
    )

    /** The part of the host the owner named (`/shop`); its pages come before those of the site around it. */
    private val ownPath =
        context.request.target.path
            .orEmpty()
            .trimEnd('/')

    private val frontier =
        PriorityQueue(
            compareByDescending<QueuedLink> { it.inside }
                .thenByDescending { it.score }
                .thenByDescending { it.unseen }
                .thenBy { it.depth }
                .thenBy { it.order },
        )

    /** Links this pass may not open yet, or at all when the limit is used up. */
    private val later = mutableListOf<QueuedLink>()

    /** Patterns that led to a page past the limit. */
    private val cut = HashSet<String>()
    private var goingOn = false
    private val queuedPatterns = HashSet<String>()
    private val visitedPatterns = HashSet<String>()

    /** Patterns this pass was shown; the passes after it are told once it has run. */
    private val offered = HashSet<String>()
    private val probes = HashMap<URI, HttpProbeResult?>()
    private val skipped = LinkedHashMap<SkipReason, Int>()
    private val shownPages = HashSet<Int>()
    private val seenRealtimeDetails = HashSet<String>()
    private val seenTransports = HashSet<RealtimeTransport>()

    /** What was found wrong on guessed pages no page has linked to so far, by their patterns. */
    private val unlinked = HashMap<String, suspend () -> Unit>()
    private var linkChecks = 0
    private var visited = 0
    private var order = 0L
    private val budget = context.request.budget
    private var share = budget.maxPages
    private val openedForms = OpenedForms(context, session, role)
    private val viewer = if (anonymous) "an anonymous visitor (not logged in)" else "a logged-in user with the role '$role'"

    /** Crawls from the target; under a limit of the whole run it reads at most [pages] pages nobody read before. */
    suspend fun run(pages: Int = budget.maxPages) {
        share = pages
        context.accumulator.role(role, anonymous)
        checkRobots()
        val target = context.request.target
        enqueue(target, depth = 0, text = "", guessed = false)
        // The site's own first page before anything guessed: a guess that only shows it again is told by it.
        frontier.poll()?.let { visit(it) }
        // Sign-in and sign-up pages only matter to visitors; logged-in users are sent away from them anyway.
        if (anonymous) seedGuesses(target)
        crawl()
        context.offeredPages += offered
        if (skipped.isNotEmpty()) {
            context.notes += "$role: links not followed: " + skipped.entries.joinToString(", ") { "${it.value} ${it.key.name.lowercase()}" }
        }
    }

    /** Reads up to [pages] more pages of those left for the end, now also outside the part of the site the owner named. */
    suspend fun goOn(pages: Int) {
        if (pages <= 0) return
        share = visited + pages
        goingOn = true
        frontier += later
        later.clear()
        crawl()
    }

    /** Whether the limit of the whole run kept this pass from a page nobody read. */
    fun leftUnread(): Boolean =
        later.any { link ->
            val pattern = UrlPatterns.of(link.url)
            pattern in cut || (pattern !in context.readPages && pattern !in visitedPatterns)
        }

    private suspend fun crawl() {
        while (frontier.isNotEmpty()) {
            // Between pages: a cancelled exploration (e.g. stopped from the panel) ends here, not after the whole pass.
            currentCoroutineContext().ensureActive()
            if (context.deadlinePassed()) break
            if (budget.wholeRun) {
                val link = frontier.poll()
                if (mayOpen(link)) visit(link) else later += link
                continue
            }
            if (visited >= budget.maxPages) {
                context.pageBudgetReached = context.pageBudgetReached || frontier.any { UrlPatterns.of(it.url) !in visitedPatterns }
                break
            }
            visit(frontier.poll())
        }
    }

    private fun mayOpen(link: QueuedLink): Boolean {
        val pattern = UrlPatterns.of(link.url)
        if (read(pattern)) return true
        val signsIn = anonymous && (link.guessed || looksLikeSignIn(pattern))
        return visited < share && (goingOn || link.inside || signsIn)
    }

    /** Whether the page is known already, so looking at it again takes nothing from a limit of the whole run. */
    private fun read(pattern: String): Boolean = pattern in context.readPages || context.accumulator.seeded(pattern)

    /**
     * Opens [urls] and learns them as this pass's role, without going on from their links: the pages of the objects a
     * trial touch created, which no list linked to while the role-based walk ran (the lists were empty then). What a
     * role may do with an object (approve, reject, assign) is offered there and nowhere else.
     */
    suspend fun look(urls: List<URI>) {
        context.accumulator.role(role, anonymous)
        for (url in urls) {
            currentCoroutineContext().ensureActive()
            if (context.deadlinePassed()) return
            if (context.policy.verdict(url) != LinkVerdict.Follow) continue
            // What the exploration created itself is looked at whatever the limit.
            visit(QueuedLink(url, budget.maxDepth, 0, order++, guessed = false), counted = false)
        }
    }

    /**
     * Reads the site's rules for automated visitors, following it on this site when it moved. A site without the file (4xx)
     * closes nothing; when nobody can tell what it closes, only the page the owner named is read.
     */
    private suspend fun checkRobots() {
        if (context.robotsChecked || !context.settings.respectRobotsTxt) return
        context.robotsChecked = true
        val rules =
            try {
                robotsRules(context.request.target.resolve("/robots.txt"))
            } catch (e: RobotsUnknownException) {
                context.robotsUnknown = true
                context.notes += "${e.message}, so it is not known which pages robots.txt closes to automated visitors: " +
                    "only the first page was read"
                context.policy = LinkPolicy(context.origin, RobotsRules.ALL_CLOSED, context.request.closed)
                return
            }
        context.policy = LinkPolicy(context.origin, rules, context.request.closed)
        if (rules.disallowCount > 0) {
            context.notes += "robots.txt keeps ${rules.disallowCount} path rule(s) out of the exploration"
        }
    }

    private class RobotsUnknownException(
        what: String,
    ) : Exception(what)

    private suspend fun robotsRules(first: URI): RobotsRules {
        var file = first
        repeat(MAX_REDIRECTS + 1) {
            val answer =
                probe(file) ?: probes.remove(file).let { probe(file) }
                    ?: throw RobotsUnknownException("${UrlPatterns.display(file)} cannot be read")
            when (answer.status) {
                OK -> {
                    return RobotsRules.parse(answer.body)
                }

                in CLIENT_ERRORS -> {
                    return RobotsRules.NONE
                }

                in REDIRECTS -> {
                    file = answer.location?.let { UrlPatterns.resolve(file, it) }?.takeIf(context.origin::contains)
                        ?: throw RobotsUnknownException("${UrlPatterns.display(file)} sends to no address of this site")
                }

                else -> {
                    throw RobotsUnknownException("${UrlPatterns.display(file)} answers HTTP ${answer.status}")
                }
            }
        }
        throw RobotsUnknownException("${UrlPatterns.display(first)} needs more than $MAX_REDIRECTS redirects")
    }

    private suspend fun seedGuesses(target: URI) {
        for (path in context.settings.seedPaths) {
            val url = UrlPatterns.resolve(target, path) ?: continue
            if (context.policy.verdict(url) != LinkVerdict.Follow) continue
            if (UrlPatterns.of(url) in queuedPatterns) continue
            val status = probe(url)?.status ?: continue
            if (status in 200..399) enqueue(url, depth = 1, text = path, guessed = true)
        }
    }

    private fun enqueue(
        url: URI,
        depth: Int,
        text: String,
        guessed: Boolean,
    ) {
        val pattern = UrlPatterns.of(url)
        if (pattern in visitedPatterns || !queuedPatterns.add(pattern)) return
        val score = Keywords.score(context.keywords, "$text ${url.rawPath.orEmpty()} ${url.rawFragment.orEmpty()}")
        val unseen = !budget.wholeRun || pattern !in context.offeredPages
        offered += pattern
        frontier += QueuedLink(url, depth, score, order++, guessed, isInside(url), unseen)
    }

    private fun isInside(url: URI): Boolean {
        val path = url.path.orEmpty()
        return path == ownPath || path.startsWith("$ownPath/") || ownPath.isEmpty()
    }

    private suspend fun visit(
        link: QueuedLink,
        counted: Boolean = true,
    ) {
        val pattern = UrlPatterns.of(link.url)
        if (!visitedPatterns.add(pattern)) return
        val answer = probe(link.url)
        if (answer != null && refusedBeforeLoading(link, pattern, answer)) return
        val load =
            try {
                load(link.url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: BrowserActionException) {
                if (OwnNetwork.failed(e.message.orEmpty())) {
                    context.notes += "$role: $pattern was not opened: the network of this machine was away (${e.message})"
                    return
                }
                context.findings.record(
                    FindingKind.HTTP_ERROR,
                    Severity.MEDIUM,
                    UrlPatterns.display(link.url),
                    "The page did not load: ${e.message}",
                    role,
                    emptyList(),
                )
                return
            }
        val finalUrl = currentUrl() ?: link.url
        if (!context.origin.contains(finalUrl)) {
            leftTheSite(pattern, finalUrl)
            return
        }
        if (load.botCheck) {
            context.notes += "$role: $pattern was not learned: the site's guard shows a bot check there, which is never answered"
            return
        }
        if (!load.came || (load.onlyLoading && link.depth > 0)) {
            val why = if (load.came) "it still said that it was loading" else "the page before it went on showing"
            if (!link.guessed) context.notes += "$role: $pattern was not learned: it never came, $why"
            return
        }
        if (load.loading) context.notes += "$role: $pattern was learned while a part of it still said that it was loading"
        val finalPattern = UrlPatterns.of(finalUrl)
        if (finalPattern != pattern) {
            if (looksLikeSignIn(finalPattern)) context.accumulator.recordDenied(role, pattern)
            if (!visitedPatterns.add(finalPattern)) return
        }
        if (link.guessed && showsNothingNew(load)) return
        // A page the seed brought (Faza 18) is opened for its links only; the page budget counts pages new to the model.
        val known = context.accumulator.seeded(finalPattern)
        if (!budget.wholeRun) {
            if (!known) visited++
        } else if (counted && !read(finalPattern)) {
            if (visited >= share) {
                // Another page than the link promised, past the limit: kept for the end.
                visitedPatterns -= setOf(pattern, finalPattern)
                cut += pattern
                later += link
                return
            }
            visited++
            context.readPages += finalPattern
        }
        context.pagesVisitedByRole.merge(role, 1, Int::plus)
        try {
            val status = answer?.takeUnless { it.isBotCheck }?.status
            val example = UrlPatterns.withQuery(link.url).takeIf { finalPattern == pattern }
            learn(finalUrl, finalPattern, link.depth, status, load, known, example, madeUp = link.guessed && finalPattern == pattern)
        } catch (e: CancellationException) {
            throw e
        } catch (e: BrowserActionException) {
            // One page that cannot be read (it navigated away mid-snapshot, the tab crashed) must not end the exploration.
            logger.warn { "Reading $finalPattern as $role failed: ${e.message}" }
            context.notes += "$role: $finalPattern could not be read: ${e.message}"
        }
    }

    /** Opens [url], once more when this machine's own network was away or changed meanwhile: that says nothing about the page. */
    private suspend fun load(url: URI): PageLoad =
        try {
            context.capture.load(session, url)
        } catch (e: BrowserActionException) {
            if (!OwnNetwork.failed(e.message.orEmpty())) throw e
            context.capture.load(session, url)
        }

    /**
     * Whether a guessed address (`/login`, `/signup`) is no page of the site: many sites, single-page applications above
     * all, answer any address with 200 and show their first page, an empty one or one "not found" page for all of them.
     * Such a guess takes nothing from the page budget, asks the model nothing and is in no draft.
     */
    private suspend fun showsNothingNew(load: PageLoad): Boolean {
        if (!load.shown) return true
        val snapshot = looked("a guessed page") { session.snapshot() } ?: return false
        return shownOf(snapshot) in shownPages
    }

    /** What a visitor sees of a page, whatever its address: its elements and its text. */
    private fun shownOf(snapshot: PageSnapshot): Int =
        listOf(snapshot.title, snapshot.elements.map { it.role to it.name }, snapshot.visibleText.trim()).hashCode()

    /** Handles an error status from the pre-check; true when the page is not opened. */
    private suspend fun refusedBeforeLoading(
        link: QueuedLink,
        pattern: String,
        answer: HttpProbeResult,
    ): Boolean {
        // A guard's answer is not the site's: a browser may be let through where a plain request is not.
        if (answer.isBotCheck) return false
        val status = answer.status
        when {
            status == 401 || status == 403 -> {
                context.accumulator.recordDenied(role, pattern)
            }

            status == 404 || status == 410 -> {
                if (!link.guessed) brokenLink(link.url, "", null, answer)
            }

            status >= 500 -> {
                httpError(link.url, answer, Severity.HIGH)
            }

            status >= 400 -> {
                httpError(link.url, answer, Severity.LOW)
            }

            else -> {
                return false
            }
        }
        return true
    }

    /** The browser ended up on another site (a redirect, a meta refresh or a script): asked, never explored. */
    private suspend fun leftTheSite(
        pattern: String,
        landed: URI,
    ) {
        context.raiseUnknown(
            "Opening $pattern sends the browser to another site (${landed.host ?: landed.scheme}). Is that expected?",
            "Seen as $role; the explorer does not follow other sites.",
            null,
            Provenance.OBSERVED,
            emptyList(),
        )
    }

    private suspend fun learn(
        url: URI,
        pattern: String,
        depth: Int,
        status: Int?,
        load: PageLoad,
        known: Boolean,
        example: String?,
        madeUp: Boolean,
    ) {
        val captured = context.capture.capture(session, role)
        val snapshot = captured.snapshot
        // The page may have moved on after its address was read (a delayed meta refresh or script): what another
        // site shows is never learned, never shown to the LLM and never followed.
        val shownAt = runCatching { URI(snapshot.url) }.getOrNull()
        if (shownAt != null && shownAt.isAbsolute && !context.origin.contains(shownAt)) {
            if (shownAt.scheme.lowercase() in WEB_SCHEMES) {
                leftTheSite(pattern, shownAt)
            } else {
                context.notes += "$role: $pattern could not be read: the browser shows ${shownAt.scheme}:"
            }
            return
        }
        shownPages += shownOf(snapshot)
        val facts = PageHeuristics.inspect(snapshot, captured.document, url)
        // A known page is not asked about again: what the AI said of it is in the seed.
        val analysis = if (known) null else context.analyst.analyse(snapshot, pattern, viewer, context.request.grounding, facts.forms)
        facts.leftOut.forEach {
            context.notes += "$role: the $it of $pattern was left out: nothing tells its fields or its button from those of another form"
        }
        val asks = context.request.askAboutForms && !known
        val reachableBy =
            context.accumulator
                .page(pattern)
                ?.reachableBy
                .orEmpty() + role
        val forms =
            if (asks) context.analyst.withTrials(snapshot, pattern, reachableBy, context.request.grounding, facts.forms) else facts.forms
        val evidence = captured.evidence
        val pageId = context.accumulator.pageIdOf(pattern)
        context.accumulator.recordPage(
            PageObservation(
                role = role,
                urlPattern = pattern,
                url = url,
                title = snapshot.title,
                purpose = analysis?.purpose,
                forms = forms.map { it.copy(evidence = evidence) },
                testIds = facts.testIds,
                linkCount = facts.links.size,
                loadMs = load.millis,
                evidence = evidence,
                lists = if (role == SiteModelAccumulator.ANONYMOUS && !UrlPatterns.hasId(pattern)) lists(url, facts) else emptyMap(),
                table = captured.document.hasTable,
                example = example,
            ),
        )
        context.emitter.emit {
            ExplorationEvent.PageVisited(
                it,
                role,
                UrlPatterns.display(url),
                pattern,
                snapshot.title,
                status,
                load.millis,
                captured.screenshot,
            )
        }
        recordActions(pageId, facts, analysis, snapshot, captured.document, evidence)
        analysis?.unknowns?.forEach { context.raiseUnknown(it.question, it.context, pageId, Provenance.INFERRED, evidence) }
        val health = healthOf(load.since)
        val findings: suspend () -> Unit = {
            recordFindings(url, facts, load, evidence)
            recordNoticed(url, analysis, evidence)
            recordBrowserHealth(url, health, evidence)
        }
        // What breaks at an address nobody links to may break only because the explorer made it up.
        if (madeUp) unlinked[pattern] = findings else findings()
        observeRealtime(pageId, evidence)
        followLinks(url, pattern, depth, facts, evidence)
        if (asks) lookBehindButtons(url, pattern, pageId, captured, facts.forms, reachableBy)
        context.modelUpdated()
    }

    /** The same mistake in a menu is on every page: it is told once. */
    private suspend fun recordNoticed(
        url: URI,
        analysis: PageAnalysis?,
        evidence: List<ArtifactId>,
    ) {
        analysis?.problems?.forEach {
            context.findings.record(
                FindingKind.AI_NOTICED,
                Severity.LOW,
                UrlPatterns.display(url),
                "'${it.quote}': ${it.problem}",
                role,
                evidence,
                key = "${FindingKind.AI_NOTICED}|${it.quote.lowercase()}",
            )
        }
    }

    /** Learns the forms that show up only behind a button of the page; the page itself is left for it. */
    private suspend fun lookBehindButtons(
        url: URI,
        pattern: String,
        pageId: String,
        page: CapturedPage,
        known: List<FormModel>,
        reachableBy: Set<String>,
    ) {
        val looked =
            openedForms.of(url, page, known, context.accumulator.selectorsOf(pageId, ActionKind.UPDATE)) { button, on ->
                candidateOf(button.ref, button.name, ActionKind.OTHER, on.snapshot, on.document)?.selector ?: byText(button)
            }
        looked.onlyShow.forEach { context.accumulator.recordOnlyShows(pageId, it) }
        looked.opened.forEach {
            val asked = context.analyst.withTrials(it.page.snapshot, pattern, reachableBy, context.request.grounding, it.forms)
            context.accumulator.recordForms(role, pageId, asked)
        }
    }

    /** A clickable text without a role, an id or a test id is only told by its words. */
    private fun byText(element: PageElement): String? =
        element.name.takeIf { it.length <= MAX_WORDS && it.none { char -> char in "\"\\\n" } }?.let { ":text-is(\"$it\")" }

    private suspend fun recordActions(
        pageId: String,
        facts: PageFacts,
        analysis: PageAnalysis?,
        snapshot: PageSnapshot,
        document: ScannedDocument,
        evidence: List<ArtifactId>,
    ) {
        val proposed =
            analysis?.actions.orEmpty().mapNotNull { proposal ->
                candidateOf(proposal.ref, proposal.name, proposal.kind, snapshot, document)?.let {
                    it to selectorsOf(proposal.ref, snapshot, document)
                }
            }
        actionsOf(facts.actions, proposed).forEach { candidate ->
            val discovered = context.accumulator.recordAction(role, pageId, candidate, evidence) ?: return@forEach
            context.emitter.emit { ExplorationEvent.ActionDiscovered(it, discovered) }
        }
    }

    /**
     * The page's actions, each control once: what code found and what the model proposed for the same button is one
     * action, whatever selector each names it by. Code's stays, as it was observed; where code only knows that a form
     * is sent, the model says what sending it does (creates an order, approves a request).
     */
    private fun actionsOf(
        found: List<ActionCandidate>,
        proposed: List<Pair<ActionCandidate, Set<String>>>,
    ): List<ActionCandidate> {
        val same = found.associateWith { action -> proposed.firstOrNull { (_, selectors) -> action.selector in selectors }?.first }
        val merged =
            found.map { action ->
                val said = same[action]?.kind
                if (action.kind == ActionKind.SUBMIT && said != null && said !in GENERAL_KINDS) action.copy(kind = said) else action
            }
        val known = found.map { it.selector }.toSet()
        return merged + proposed.filter { (_, selectors) -> selectors.none { it in known } }.map { it.first }
    }

    /** Every selector the element with snapshot [ref] may be named by. */
    private fun selectorsOf(
        ref: Int,
        snapshot: PageSnapshot,
        document: ScannedDocument,
    ): Set<String> {
        val element = snapshot.elements.firstOrNull { it.ref == ref } ?: return emptySet()
        return setOfNotNull(
            element.testId?.let(Selectors::testId),
            domIdOf(document, ref)?.let(Selectors::id),
            element.name.takeIf { it.isNotBlank() }?.let { Selectors.role(element.role, it) },
        )
    }

    /**
     * An LLM-proposed action as a candidate; plain navigation links are left to the page list. A proposal that points
     * at a field one fills in (an input, select or textarea, not a button) cannot be what creates, changes or approves
     * anything, whatever kind the model gave it: what sends the form does. It is kept as [ActionKind.OTHER], so no test
     * idea and no trial touch is built on "create with the title field".
     */
    private fun candidateOf(
        ref: Int,
        name: String,
        kind: ActionKind,
        snapshot: PageSnapshot,
        document: ScannedDocument,
    ): ActionCandidate? {
        val element = snapshot.elements.firstOrNull { it.ref == ref } ?: return null
        if (kind == ActionKind.NAVIGATE && element.role == "link") return null
        val selector =
            element.testId?.let(Selectors::testId)
                ?: domIdOf(document, ref)?.let(Selectors::id)
                ?: element.name.takeIf { it.isNotBlank() && element.role !in PageSnapshot.OWN_ROLES }?.let {
                    Selectors.role(
                        element.role,
                        it,
                    )
                }
                ?: return null
        val field = (document.forms.flatMap { it.fields } + document.looseFields).any { it.ref == ref }
        val settled = if (field && kind !in FIELD_KINDS) ActionKind.OTHER else kind
        return ActionCandidate(name, settled, selector, null, null, Provenance.INFERRED)
    }

    /** The DOM `id` of the field or button with snapshot [ref], if it has one. */
    private fun domIdOf(
        document: ScannedDocument,
        ref: Int,
    ): String? {
        val fields = document.forms.flatMap { it.fields } + document.looseFields
        val buttons = document.forms.flatMap { it.buttons } + document.looseButtons
        return fields.firstOrNull { it.ref == ref }?.id ?: buttons.firstOrNull { it.ref == ref }?.id
    }

    private suspend fun recordFindings(
        url: URI,
        facts: PageFacts,
        load: PageLoad,
        evidence: List<ArtifactId>,
    ) {
        val page = UrlPatterns.display(url)
        val settings = context.settings
        val loadMs = load.millis
        if (!load.shown) {
            context.findings.record(
                FindingKind.UNEXPECTED_UI,
                Severity.MEDIUM,
                page,
                "The page loaded and stayed empty: no element and no text within ${settings.pageSettleTimeout} after it.",
                role,
                evidence,
            )
        }
        if (loadMs >= settings.slowPageMs) {
            val severity = if (loadMs >= settings.verySlowPageMs) Severity.HIGH else Severity.MEDIUM
            context.findings.record(
                FindingKind.SLOW_PAGE,
                severity,
                page,
                "The page took $loadMs ms to load (threshold ${settings.slowPageMs} ms), measured by the harness.",
                role,
                evidence,
            )
        }
        if (facts.accessibilityIssues.isNotEmpty()) {
            val severity = if (PageHeuristics.hasUnnamedFields(facts.accessibilityIssues)) Severity.MEDIUM else Severity.LOW
            context.findings.record(FindingKind.ACCESSIBILITY, severity, page, facts.accessibilityIssues.joinToString("; "), role, evidence)
        }
        if (facts.anomalies.isNotEmpty()) {
            context.findings.record(
                FindingKind.UNEXPECTED_UI,
                Severity.MEDIUM,
                page,
                "The page shows text that looks like a leaked error: " + facts.anomalies.joinToString(" | "),
                role,
                evidence,
            )
        }
    }

    /**
     * What the browser itself saw go wrong since the page started loading (script errors, failed requests to the site)
     * and whether the page fits a phone's screen. A message other pages repeat is one finding with all of them.
     * A session that cannot tell reports nothing, never a problem.
     */
    private suspend fun recordBrowserHealth(
        url: URI,
        seen: SeenHealth,
        evidence: List<ArtifactId>,
    ) {
        val page = UrlPatterns.display(url)
        val settings = context.settings
        val (health, overflow) = seen
        health?.consoleErrors.orEmpty().forEach {
            val detail = "The page reported a script error: $it"
            context.findings.recordMessage(FindingKind.CONSOLE_ERROR, Severity.MEDIUM, page, it, detail, role, evidence)
        }
        health?.failedRequests.orEmpty().forEach {
            val severity = if (serverError(it)) Severity.HIGH else Severity.MEDIUM
            val detail = "A request of the page to the site failed: $it"
            context.findings.recordMessage(FindingKind.FAILED_REQUEST, severity, page, it, detail, role, evidence)
        }
        if (overflow != null && overflow > settings.mobileTolerancePx) {
            context.findings.record(
                FindingKind.MOBILE_OVERFLOW,
                Severity.MEDIUM,
                page,
                "At ${settings.phoneWidth}x${settings.phoneHeight} (a phone) the page is $overflow px wider than the screen: " +
                    "part of it is cut off or scrolls sideways.",
                role,
                evidence,
            )
        }
    }

    /** What the browser saw while the page was open: read at once, since the next page takes its place. */
    private data class SeenHealth(
        val page: PageHealth?,
        val overflow: Int?,
    )

    private suspend fun healthOf(since: HarnessTimestamp): SeenHealth {
        val settings = context.settings
        return SeenHealth(
            looked("the page's health") { session.health(since, settings.slowPageMs.milliseconds) },
            looked("the page at a phone's width") { session.horizontalOverflow(settings.phoneWidth, settings.phoneHeight) },
        )
    }

    /** [look] at the page; a session that cannot tell (it answers with a browser error) gives null, not a finding. */
    private suspend fun <T> looked(
        what: String,
        look: suspend () -> T,
    ): T? =
        try {
            look()
        } catch (e: CancellationException) {
            throw e
        } catch (e: BrowserActionException) {
            logger.debug { "Reading $what as $role failed: ${e.message}" }
            null
        }

    /** `GET /api/x -> 500`: the site itself failed, not the request. */
    private fun serverError(request: String): Boolean =
        request
            .substringAfterLast("-> ", "")
            .trim()
            .toIntOrNull()
            ?.let { it >= SERVER_ERROR } == true

    private suspend fun observeRealtime(
        pageId: String,
        evidence: List<ArtifactId>,
    ) {
        val observation =
            try {
                session.networkObservation()
            } catch (e: CancellationException) {
                throw e
            } catch (e: BrowserActionException) {
                logger.debug { "network observation failed for $role: ${e.message}" }
                return
            }
        val newDetails = observation.details.filter { seenRealtimeDetails.add(it) }
        observation.transports.forEach { transport ->
            val details = newDetails.filter { it.startsWith(DETAIL_PREFIX.getValue(transport)) }
            if (seenTransports.add(transport) || details.isNotEmpty()) {
                context.accumulator.recordRealtime(transport, details, pageId, role, evidence)
            }
        }
    }

    /**
     * The object pages [page] lists (`/posts/{id}` and the like, on this site), with how many different objects it
     * shows; a list is two objects or more, since one link to an object is a feature, not a list.
     */
    private fun lists(
        page: URI,
        facts: PageFacts,
    ): Map<String, Int> =
        facts.links
            .mapNotNull { UrlPatterns.resolve(page, it.href) }
            .filter { context.origin.contains(it) }
            .map { UrlPatterns.of(it) to UrlPatterns.display(it).trimEnd('/') }
            .filter { (pattern, _) -> pattern.endsWith("/${UrlPatterns.ID}") && pattern.split('/').count { it == UrlPatterns.ID } == 1 }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, paths) -> paths.distinct().size }
            .filterValues { it >= MIN_LIST }

    private suspend fun followLinks(
        page: URI,
        pattern: String,
        depth: Int,
        facts: PageFacts,
        evidence: List<ArtifactId>,
    ) {
        for (link in facts.links) {
            val url = UrlPatterns.resolve(page, link.href) ?: continue
            val verdict = context.policy.verdict(url, link.text)
            if (verdict is LinkVerdict.Skip) {
                skipped.merge(verdict.reason, 1, Int::plus)
                continue
            }
            val linkPattern = UrlPatterns.of(url)
            context.accumulator.recordLink(url)
            unlinked.remove(linkPattern)?.invoke()
            val known = linkPattern in visitedPatterns || linkPattern in queuedPatterns
            if (!known && depth + 1 <= budget.maxDepth) {
                enqueue(url, depth + 1, link.text, guessed = false)
            } else if (url !in probes && linkChecks < context.settings.maxLinkChecks) {
                linkChecks++
                val answer = probe(url) ?: continue
                if (!answer.isBotCheck &&
                    (answer.status == 404 || answer.status == 410)
                ) {
                    brokenLink(url, link.text, pattern, answer, evidence)
                }
            }
        }
    }

    private suspend fun brokenLink(
        url: URI,
        text: String,
        fromPattern: String?,
        answer: HttpProbeResult,
        pageEvidence: List<ArtifactId> = emptyList(),
    ) {
        val http = context.capture.httpEvidence(role, answer.status, answer.body)
        val link = listOfNotNull("Link", text.takeIf { it.isNotBlank() }?.let { "'$it'" }, fromPattern?.let { "on $it" }).joinToString(" ")
        context.findings.record(
            FindingKind.BROKEN_LINK,
            Severity.MEDIUM,
            UrlPatterns.display(url),
            "$link points to ${UrlPatterns.display(url)}, which answers ${answer.status}.",
            role,
            pageEvidence + http,
            key = "${FindingKind.BROKEN_LINK}|${UrlPatterns.display(url)}",
        )
    }

    private suspend fun httpError(
        url: URI,
        answer: HttpProbeResult,
        severity: Severity,
    ) {
        val http = context.capture.httpEvidence(role, answer.status, answer.body)
        context.findings.record(
            FindingKind.HTTP_ERROR,
            severity,
            UrlPatterns.display(url),
            "The page answers ${answer.status}.",
            role,
            listOf(http),
        )
    }

    /**
     * GET without following redirects, with this viewpoint's cookies; null when the request itself failed. The full
     * address is sent (and checked by the read-only session), so a caller's session opened with another base URL can
     * never be probed off the target. Logs show the address without its query, which may carry tokens.
     */
    private suspend fun probe(url: URI): HttpProbeResult? {
        if (url in probes) return probes[url]
        val address = url.toString().substringBefore('#')
        val answer =
            try {
                session.request("GET", address)
            } catch (e: CancellationException) {
                throw e
            } catch (e: BrowserActionException) {
                logger.debug { "GET ${UrlPatterns.display(url)} as $role failed: ${e.message}" }
                null
            }
        probes[url] = answer
        return answer
    }

    private suspend fun currentUrl(): URI? =
        try {
            URI(session.currentUrl())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }

    private fun looksLikeSignIn(pattern: String): Boolean = Keywords.containsStem(pattern, SIGN_IN_WORDS)

    private companion object {
        /** The kinds a field one fills in may keep when the model proposes it as an action. */
        val FIELD_KINDS = setOf(ActionKind.NAVIGATE, ActionKind.SUBMIT, ActionKind.OTHER)

        /** Kinds that do not say what an action does to the site's data. */
        val GENERAL_KINDS = setOf(ActionKind.SUBMIT, ActionKind.NAVIGATE, ActionKind.OTHER)

        val WEB_SCHEMES = setOf("http", "https")
        val SIGN_IN_WORDS = setOf("login", "signin", "sign", "auth", "daxil", "giriş", "войти", "вход", "vhod", "oturum")

        /** A clickable text longer than this is a card, not a button. */
        const val MAX_WORDS = 40

        /** The fewest objects a page shows for them to count as a list ([PageModel.lists]). */
        const val MIN_LIST = 2
        const val SERVER_ERROR = 500
        const val OK = 200
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
        val CLIENT_ERRORS = 400..499

        /** How often `robots.txt` may send on, as RFC 9309 asks. */
        const val MAX_REDIRECTS = 5

        /** How the browser adapter labels each transport in its details. */
        val DETAIL_PREFIX =
            mapOf(RealtimeTransport.WEBSOCKET to "WebSocket", RealtimeTransport.SSE to "SSE", RealtimeTransport.POLLING to "Polling")
    }
}
