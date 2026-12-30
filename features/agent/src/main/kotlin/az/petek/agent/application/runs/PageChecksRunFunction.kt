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

package az.petek.agent.application.runs

import az.petek.agent.application.RunFunction
import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.AgentRuntime
import az.petek.agent.domain.FailureReason
import az.petek.agent.domain.StepContext
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.HttpProbeResult
import az.petek.browser.domain.PageFacts
import az.petek.browser.domain.isBotCheck
import az.petek.core.model.PathSegments
import az.petek.evidence.domain.PageProblems
import az.petek.evidence.domain.StepStatus
import kotlinx.coroutines.delay
import java.net.URI
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * `page_checks`: what a visitor sees on each page, checked by code (Faza 19, the showcase cards). Only reads, so it
 * may run in a visitor run. For every page of `pages` (path keys or `/paths`, comma-separated; default `home`) it runs
 * the `checks` asked (comma-separated; default all):
 *
 * - `anchors`: every in-page link (`#section`) names an element that exists;
 * - `images`: every image that finished loading shows pixels (none is broken);
 * - `alt`: every image has an `alt` text (an empty one marks a decorative image and counts);
 * - `meta`: the page has a title, one main heading (`h1`), a description and a language, and no two pages share a
 *   title;
 * - `leaks`: no word of a program stands where a value belongs (`undefined`, `NaN`, `[object Object]`, `{{name}}`) and no
 *   sign is shown as its code (`&amp;`); a page that speaks of programming is not judged ([LeakedText]);
 * - `totals`: a total is the sum of the lines above it (`2 x 3 AZN`); a page with any other amount on it, such as a
 *   delivery fee or a discount, is not judged ([PageTotals]), unless a summary names each of them beside a subtotal: then a
 *   tax or a discount in percent is that share, and all of them make the total ([OrderSums]);
 * - `plural`: a counter of an English page does not name one thing in the plural (`1 items`), a small fault listed after
 *   the others ([CounterText]);
 * - `repeats`: a sentence does not stand twice, one right under the other, a small fault too ([RepeatedText]);
 * - `formats`: no value is shown as a program holds it (`8506.788016184606`), nor sums of one currency in two ways
 *   ([ValueFormats]);
 * - `access`: a visitor with a screen reader or without a mouse can use the page: names of fields and buttons, the reach
 *   and the order of the Tab key, contrast ([AccessWords]); told once for all pages that share it;
 * - `privacy`: a field for a password or a PIN hides what is typed, no card is shown with its whole number, and no box
 *   that agrees to advertising is ticked ahead on a sign-up form ([PrivacyWords]);
 * - `counts`: the number the page gives for its list is the number of its entries; `order`: a list said to be newest first
 *   does not start with the oldest, and dates stand by the day, not by their first digits ([DateOrder]);
 *   `objects`: a list entry opens its own page, not another entry's (the first, middle
 *   and last are opened). They look at the page's largest list of links on a desktop screen ([ShownList]), the dates at its
 *   main list or table;
 *   The entry's only price or date must be named on that page too;
 * - `next`: the next page of a list ("Next", `?page=2`) does not show the very same entries again;
 * - `outbound`: the links to other sites answer; up to `max_outbound` (default 40) distinct addresses are asked once,
 *   and only an answer of 404 or 410, or none at all, is a dead link: 401, 403, 405, 429, 999 and 5xx mean the other
 *   site refuses automated visitors, which is noted, not reported;
 * - `mirrors`: the page's language versions (`hreflang`, the showcase card "language mirrors differ"): each answers
 *   (a version that answers 404 is the card "a deep link is 404 in one language"), and one on the same site says it is
 *   in the language it is named for and names the page back among its own versions; up to `max_mirrors` (default 30)
 *   distinct versions are looked at once. A version on another site is only asked whether it answers;
 * - `lists`: a list everyone sees is not empty (the showcase card "empty list"). The argument `lists` names, per page,
 *   the object pages it lists and how many objects the explorer saw there as a visitor (`page>objects>seen`, the id
 *   segment of the object page written as an asterisk); the page must show at least one link to such an object. It is
 *   looked at on a desktop screen only, as the explorer saw it: a phone layout may fold a list away.
 *
 * With `share: work` the step's testers split the pages and devices between them (each job a page on a phone, tablet
 * or desktop), with `share: pages` the pages (duplicate titles are then compared within a tester's pages only), and
 * with `share: links` each checks every page but asks about only its share of the links to other sites ([PageShare]).
 *
 * Every problem is listed in the outcome (`unhealthy_page`, a finding about the site); the browser ends on the first
 * page that went wrong, so the step's screenshot shows it. A clean site passes. A page without a meta description is
 * advice, not a problem: it is recorded as a passed `advice` note and named in a passing outcome, and never fails the
 * step or counts among its problems.
 */
internal class PageChecksRunFunction(
    private val engine: RunEngine,
) : RunFunction {
    override val name: String = RunFunctions.PAGE_CHECKS

    override suspend fun execute(
        runtime: AgentRuntime,
        args: Map<String, String>,
        step: StepContext,
    ): ActionOutcome =
        engine.execute(name, runtime, step) {
            val checks = list(args["checks"]).ifEmpty { ALL_CHECKS }.toSet()
            val unknown = checks - ALL_CHECKS.toSet()
            if (unknown.isNotEmpty()) {
                val known = ALL_CHECKS.joinToString()
                throw RunFailure(FailureReason.MISSING_PREREQUISITE, "page_checks knows $known, not ${unknown.joinToString()}")
            }
            PageShare.problem(args)?.let { throw RunFailure(FailureReason.MISSING_PREREQUISITE, "page_checks: $it") }
            val jobs = PageShare.jobs(list(args["pages"]).ifEmpty { listOf("home") }, args, step.share)
            val maxOutbound = args["max_outbound"]?.toIntOrNull() ?: DEFAULT_MAX_OUTBOUND
            val maxMirrors = args["max_mirrors"]?.toIntOrNull() ?: DEFAULT_MAX_MIRRORS
            val problems = mutableListOf<String>()
            // What would make the site better but is no defect: said in the outcome, never a failure.
            val advice = mutableListOf<String>()
            // Small things of a text, listed after every other problem: the outcome names ten.
            val small = mutableListOf<String>()
            // What a page says of itself wrongly is mostly one fault of the frame around all pages: told once, with its pages.
            val heads = LinkedHashMap<String, MutableSet<String>>()
            // The same picture is broken on every screen and on every page that shows it: told once as well, but first.
            val shared = LinkedHashMap<String, MutableSet<String>>()
            val titles = LinkedHashMap<String, MutableSet<String>>()
            val outbound = LinkedHashMap<String, String>()
            // One entry per page, whatever its spelling (`/en/about` and `/en/about/`), holding the address first named.
            val mirrors = LinkedHashMap<String, Pair<String, Mirror>>()
            val lists = listsOf(args[LISTS])
            val screens = Screens(this)
            var firstFailing: PageShare.Job? = null
            try {
                for (job in jobs) {
                    screens.show(job.device)
                    val ref = job.page
                    val path = addressOf(ref)
                    val where = job.where(path)
                    val before = problems.size
                    if (!opens(ref)) continue
                    val facts = factsOf(path)
                    if (facts == null) {
                        note("page facts of $where", StepStatus.SKIPPED, "the browser could not read the page")
                        continue
                    }
                    val parts =
                        buildList {
                            if ("anchors" in checks) {
                                facts.missingAnchors.forEach { add("links to $it, which names no element on the page") }
                            }
                            if ("images" in checks) {
                                brokenImages(ref, facts).forEach { add("has a broken picture: the image $it does not load") }
                            }
                            if ("alt" in checks) altProblem(facts)?.let(::add)
                            if (PRIVACY in checks) {
                                addAll(
                                    PrivacyWords.problems(facts, act("read what $path tells") { runtime.session.snapshot().visibleText }),
                                )
                            }
                        }
                    parts.forEach { shared.getOrPut(it) { linkedSetOf() } += where }
                    if (parts.isNotEmpty() && firstFailing == null) firstFailing = job
                    if ("meta" in checks) {
                        metaProblems(facts).forEach { heads.getOrPut(it) { linkedSetOf() } += where }
                        if (firstFailing == null && metaProblems(facts).isNotEmpty()) firstFailing = job
                        if (facts.description.isNullOrBlank()) advice += "$where has no description (meta description)"
                        facts.title
                            .trim()
                            .takeIf { it.isNotEmpty() }
                            ?.let { titles.getOrPut(it) { linkedSetOf() } += path }
                    }
                    if ("outbound" in checks && job.asksLinks) {
                        val here = hostOf(runtime.session.currentUrl())
                        facts.links
                            .filter { external(it.url, here) }
                            .forEach { outbound.putIfAbsent(withoutFragment(it.url), path) }
                    }
                    if (LISTS in checks && (job.device == null || job.device == Device.DESKTOP)) {
                        lists[ref].orEmpty().forEach { list ->
                            val shown =
                                facts.links
                                    .mapNotNull { linkPath(it.url) }
                                    .filter(list::lists)
                                    .distinct()
                            if (shown.isEmpty()) {
                                problems += "$where shows no ${list.objects} of its list (the explorer saw ${list.seen} there as a visitor)"
                            }
                        }
                    }
                    if (ACCESS in checks) {
                        act("read who can use $path") { runtime.session.accessFacts() }?.let(AccessWords::problems).orEmpty().forEach {
                            heads.getOrPut(it) { linkedSetOf() } += where
                            if (firstFailing == null) firstFailing = job
                        }
                    }
                    if ("leaks" in checks || "totals" in checks || FORMATS in checks) {
                        val text = act("read the texts of $path") { runtime.session.snapshot().visibleText }
                        if ("leaks" in checks) LeakedText.problem(text)?.let { problems.add(0, "$where $it") }
                        if (FORMATS in checks) ValueFormats.problems(text).forEach { problems.add(0, "$where $it") }
                        // First of all: the outcome names ten problems, and wrong money must not hide behind missing titles.
                        if ("totals" in checks) {
                            (listOfNotNull(PageTotals.problem(text)) + OrderSums.of(text)?.problems().orEmpty())
                                .forEach { problems.add(0, "$where $it") }
                        }
                    }
                    val slips =
                        listOfNotNull(
                            if (PLURAL in
                                checks
                            ) {
                                pluralOfOne(path, facts)
                            } else {
                                null
                            },
                            if (REPEATS in checks) repeated(path) else null,
                        )
                    small += slips.map { "$where $it" }
                    if (slips.isNotEmpty() && firstFailing == null) firstFailing = job
                    if (checks.any { it in LIST_CHECKS } && (job.device == null || job.device == Device.DESKTOP)) {
                        val said = listProblems(facts, ref, checks)
                        // One order is told once, by the addresses of the entries or by their dates.
                        val dates = if ("order" in checks && said.none { ShownList.OLDEST_FIRST in it }) dateOrder(path, facts) else null
                        problems.addAll(0, (said + listOfNotNull(dates)).map { "$where $it" })
                    }
                    if ("mirrors" in checks && job.asksLinks) {
                        val here = runtime.session.currentUrl()
                        facts.alternates
                            .filterNot { sameAddress(it.url, here) }
                            .forEach { mirrors.putIfAbsent(addressKey(it.url), withoutFragment(it.url) to Mirror(path, here, it.language)) }
                    }
                    if (problems.size > before && firstFailing == null) firstFailing = job
                }
                problems += shared.map { (words, pages) -> onPages(words, pages) }
                if ("meta" in checks) {
                    titles.filterValues { it.size > 1 }.forEach { (title, pages) ->
                        problems += "${pages.joinToString()} share the title \"$title\""
                    }
                }
                val unverified = mutableListOf<String>()
                if ("outbound" in checks) {
                    PageShare.links(outbound.entries.take(maxOutbound), args, step.share).forEach { (url, page) ->
                        val status =
                            probe("check the link to $url", {
                                try {
                                    runtime.session.request("GET", url, null).judgedStatus()
                                } catch (_: BrowserActionException) {
                                    NO_ANSWER
                                }
                            }) { it != NO_ANSWER && it !in DEAD }
                        when {
                            status == NO_ANSWER -> problems += "$page links to $url, which does not answer"
                            status in DEAD -> problems += "$page links to $url, which answers $status"
                            status >= REFUSED_FROM -> unverified += if (status == BOT_CHECKED) "$url (a bot check)" else "$url ($status)"
                        }
                    }
                }
                if ("mirrors" in checks) {
                    PageShare.links(mirrors.values.take(maxMirrors), args, step.share).forEach { (url, mirror) ->
                        problems += mirrorProblems(runtime, url, mirror)
                    }
                }
                problems += heads.map { (words, pages) -> onPages(words, pages) }
                problems += small.distinct()
                val skipped =
                    if (unverified.isEmpty()) "" else " ${unverified.size} link(s) to sites that refuse automated visitors were not judged."
                if (advice.isNotEmpty()) note("advice", StepStatus.PASSED, advice.joinToString("; "))
                if (problems.isEmpty()) {
                    val advised =
                        if (advice.isEmpty()) "" else " Advice (${advice.size}): ${advice.take(MAX_LISTED).joinToString("; ")}"
                    succeeded("Checked ${jobs.size} page(s) for ${checks.sorted().joinToString()}: nothing wrong.$skipped$advised")
                } else {
                    firstFailing?.takeIf { it != jobs.last() }?.let { job ->
                        screens.show(job.device)
                        opensOrSkips(job.page)
                    }
                    captureScreenshot()
                    note("problems found", StepStatus.FAILED, problems.joinToString("; "))
                    failed(FailureReason.UNHEALTHY_PAGE, PageProblems.said(problems.size, problems.take(MAX_LISTED)) + skipped)
                }
            } finally {
                screens.restore()
            }
        }

    /** A counter that says `1 items`; one still counting up is read again and only what stays is told. */
    private suspend fun RunTrace.pluralOfOne(
        path: String,
        facts: PageFacts,
    ): String? {
        suspend fun read() =
            CounterText.problem(act("read the counters of $path") { runtime.session.snapshot().visibleText }, facts.language)
        val first = read() ?: return null
        delay(LIST_WAIT)
        return first.takeIf { it == read() }
    }

    private suspend fun RunTrace.repeated(path: String): String? {
        val said = RepeatedText.problem(act("read the texts of $path") { runtime.session.snapshot().visibleText })
        return said?.let {
            if (runtime.session
                    .snapshot()
                    .visibleText
                    .let(RepeatedText::problem) == it
            ) {
                it
            } else {
                null
            }
        }
    }

    /** The dates of the page's list in an order nobody wants ([DateOrder]); told when they stand so a moment later too. */
    private suspend fun RunTrace.dateOrder(
        path: String,
        facts: PageFacts,
    ): String? {
        suspend fun read(): String? {
            val list = act("read the dates of the list of $path") { runtime.session.listFacts() } ?: return null
            return DateOrder.problem(list, runtime.session.snapshot().visibleText, facts.sectionHeadings, now().wall)
        }
        val first = read() ?: return null
        delay(LIST_WAIT)
        return first.takeIf { it == read() }
    }

    /** What the page's own list contradicts ([ShownList]); the page is open again afterwards. */
    private suspend fun RunTrace.listProblems(
        facts: PageFacts,
        page: String,
        checks: Set<String>,
    ): List<String> {
        val list = ShownList.of(facts.links, currentUrl()) ?: return emptyList()
        val found = mutableListOf<String>()
        val text = act("read the list of $page") { runtime.session.snapshot().visibleText }
        if ("counts" in checks && list.wrongCount(text, facts.headings) != null) {
            // A page that loads its list after its number is given a moment, and one that shows a part is not judged.
            delay(LIST_WAIT)
            val now = act("read the list of $page again") { runtime.session.pageFacts() } ?: facts
            val again =
                ShownList.of(now.links, currentUrl())?.wrongCount(runtime.session.snapshot().visibleText, now.headings) { said ->
                    // An entry without a link is an entry too.
                    ROWS.any { runtime.session.count(it) == said }
                }
            val partial =
                runtime.session.rowsWith(list.entries.last().title)?.partial == true || now.links.any { PAGED.containsMatchIn(it.url) }
            if (again != null && !partial) found += again
        }
        if ("order" in checks) list.wrongOrder(text)?.let { found += it }
        if ("objects" in checks) {
            val telling = list.telling()
            for (entry in telling) {
                if (!opensOrSkips(entry.path)) continue
                val shown = act("read ${entry.path}") { runtime.session.pageFacts() } ?: continue
                val problem =
                    runtime.session.snapshot().visibleText.let { text ->
                        list.wrongObject(entry, shown.headings, shown.title, text) ?: list.wrongDetail(entry, text)
                    }
                if (problem != null) {
                    found += problem
                    break
                }
            }
            if (telling.isNotEmpty() && !opensOrSkips(page)) return found
        }
        if ("next" in checks) sameNextPage(facts, list, page)?.let { found += it }
        return found
    }

    /** What is wrong with the page after this one of a list: the very same entries in the same order. */
    private suspend fun RunTrace.sameNextPage(
        facts: PageFacts,
        list: ShownList,
        page: String,
    ): String? {
        val here = currentUrl()
        val next =
            facts.links.firstOrNull {
                SiteWords.NEXT.matches(it.text.trim()) && PAGED.containsMatchIn(it.url) && it.url != here &&
                    ShownList.pathOf(it.url) == ShownList.pathOf(here)
            } ?: return null
        if (!opensOrSkips(next.url)) return null
        val then = act("read the next page of $page") { runtime.session.pageFacts() }?.let { ShownList.of(it.links, currentUrl()) }
        opensOrSkips(page)
        val same = then != null && list.addresses.size >= MIN_PAGE && then.addresses.toList() == list.addresses.toList()
        return "has a next page (${next.url.substringAfter(
            '?',
            "",
        ).let { "?$it" }}) that shows the same ${list.addresses.size} entries".takeIf {
            same
        }
    }

    /**
     * A list of [objects] (an object page, its id segment an asterisk) the explorer saw a page show [seen] of; a link is
     * one of them when its path, its ids written the same way ([PathSegments], the explorer's own rule), is [objects].
     */
    private class ListOf(
        val objects: String,
        val seen: Int,
    ) {
        fun lists(path: String): Boolean = PathSegments.generalize(path, "*") == PathSegments.generalize(objects, "*")
    }

    /** The `lists` argument by page; entries that are not `page>objects>seen` are left out. */
    private fun listsOf(text: String?): Map<String, List<ListOf>> =
        list(text)
            .mapNotNull { entry ->
                val parts = entry.split('>')
                val seen = parts.getOrNull(2)?.trim()?.toIntOrNull()
                if (parts.size != LIST_PARTS || seen == null || !parts[1].trim().startsWith("/")) return@mapNotNull null
                parts[0].trim() to ListOf(parts[1].trim(), seen)
            }.groupBy({ it.first }, { it.second })

    /** The path of [url] (absolute or not), or null when it is not an address. */
    private fun linkPath(url: String): String? = ShownList.pathOf(url).takeIf { it != "/" }

    /** A language version named by the page [page] (at [from]) as its [language] version. */
    private data class Mirror(
        val page: String,
        val from: String,
        val language: String,
    )

    /**
     * What is wrong with the version at [url]: it does not answer, or (on the same site) it says it is in another
     * language than it is named for, or does not name the page back.
     */
    private suspend fun RunTrace.mirrorProblems(
        runtime: AgentRuntime,
        url: String,
        mirror: Mirror,
    ): List<String> {
        val named = "${mirror.page} names $url as its ${mirror.language} version"
        val status =
            probe("check the ${mirror.language} version $url", {
                try {
                    runtime.session.request("GET", url, null).judgedStatus()
                } catch (_: BrowserActionException) {
                    NO_ANSWER
                }
            }) { it != NO_ANSWER && (it < REFUSED_FROM || it == BOT_CHECKED) }
        if (status == NO_ANSWER) return listOf("$named, which does not answer")
        if (status >= REFUSED_FROM && status != BOT_CHECKED) return listOf("$named, which answers $status")
        if (external(url, hostOf(mirror.from))) return emptyList()
        // The browser waits a bot check of the site itself out.
        if (!opensOrSkips(url)) return emptyList()
        val facts = act("read the ${mirror.language} version $url") { runtime.session.pageFacts() } ?: return emptyList()
        val declared = facts.language?.trim().orEmpty()
        return listOfNotNull(
            when {
                mirror.language.equals(ANY_LANGUAGE, ignoreCase = true) -> null
                declared.isEmpty() -> "$url, the ${mirror.language} version of ${mirror.page}, does not name its language (html lang)"
                !primary(declared).equals(primary(mirror.language), ignoreCase = true) -> "$named, but it says it is in $declared"
                else -> null
            },
            "$url does not name ${mirror.page} back among its language versions".takeIf {
                facts.alternates.none { sameAddress(it.url, mirror.from) }
            },
        )
    }

    /** The language of a language tag: `en` of `en-GB`. */
    private fun primary(tag: String): String = tag.substringBefore('-').substringBefore('_')

    /** Whether [a] and [b] are the same page: host (when both have one), path without a trailing slash, and query. */
    private fun sameAddress(
        a: String,
        b: String,
    ): Boolean {
        val first = runCatching { URI(withoutFragment(a)) }.getOrNull() ?: return false
        val second = runCatching { URI(withoutFragment(b)) }.getOrNull() ?: return false
        val hosts = first.host == null || second.host == null || first.host.equals(second.host, ignoreCase = true)
        return hosts && pathOf(first) == pathOf(second) && first.query == second.query
    }

    /** One spelling of [url]'s page: its host, path without a trailing slash, and query. */
    private fun addressKey(url: String): String {
        val uri = runCatching { URI(withoutFragment(url)) }.getOrNull() ?: return url
        return uri.host?.lowercase().orEmpty() + pathOf(uri) + (uri.query?.let { "?$it" } ?: "")
    }

    private fun pathOf(uri: URI): String =
        uri.path
            .orEmpty()
            .trimEnd('/')
            .ifEmpty { "/" }

    private fun altProblem(facts: PageFacts): String? {
        val missing = facts.images.filter { it.alt == null }
        if (missing.isEmpty()) return null
        return "has ${missing.size} image(s) without alt text (" + missing.take(ALT_EXAMPLES).joinToString { it.src } + ")"
    }

    /** `/a (phone) has no title`, or for several pages `/a, /b, /c and 4 more: has no title`. */
    private fun onPages(
        words: String,
        places: Set<String>,
    ): String {
        val pages = places.map { it.substringBefore(" (") }.distinct()
        if (pages.size == 1) return "${places.first()} $words"
        val more = pages.size - MAX_PAGES_NAMED
        return pages.take(MAX_PAGES_NAMED).joinToString() + (if (more > 0) " and $more more" else "") + ": each $words"
    }

    private fun metaProblems(facts: PageFacts): List<String> =
        listOfNotNull(
            "has no title".takeIf { facts.title.isBlank() },
            "has no main heading (h1)".takeIf { facts.headings.isEmpty() },
            "has ${facts.headings.size} main headings (h1)".takeIf { facts.headings.size > 1 },
            "does not name its language (html lang)".takeIf { facts.language.isNullOrBlank() },
        )

    /** A web address on another host than [here], the host of the page the link is on. */
    private fun external(
        url: String,
        here: String?,
    ): Boolean {
        val address = runCatching { URI(url) }.getOrNull() ?: return false
        val host = address.host?.lowercase() ?: return false
        return address.scheme?.lowercase() in WEB_SCHEMES && host != here
    }

    private fun hostOf(url: String): String? = runCatching { URI(url).host?.lowercase() }.getOrNull()

    /**
     * What a visitor sees on the page. One without a heading may still be putting itself together behind its menu, with
     * nothing asked of the site that could be waited for: it is read once more a moment later.
     */
    private suspend fun RunTrace.factsOf(path: String): PageFacts? {
        val facts = act("read what a visitor sees on $path") { runtime.session.pageFacts() } ?: return null
        if (facts.headings.isNotEmpty()) return facts
        delay(HEADING_WAIT)
        return act("read what a visitor sees on $path once more") { runtime.session.pageFacts() } ?: facts
    }

    /**
     * The images that show nothing. One whose address answers well when asked for may only have been slow or cut off: the
     * page is opened once more, and it counts when it shows nothing then too.
     */
    private suspend fun RunTrace.brokenImages(
        ref: String,
        facts: PageFacts,
    ): List<String> {
        val broken =
            facts.images
                .filterNot { it.loaded }
                .map { it.src }
                .take(MAX_LISTED)
        val answers = broken.associateWith { answerOf(it) }
        // What stands behind a bot check cannot be told to be missing.
        val told = broken.filter { answers[it] != BOT_CHECKED }
        if (told.none { answers[it] in ANSWERED } || !opens(ref)) return told
        val again = act("look at the images once more") { runtime.session.pageFacts() } ?: return told
        val loaded =
            again.images
                .filter { it.loaded }
                .map { it.src }
                .toSet()
        return told - loaded
    }

    private suspend fun RunTrace.answerOf(src: String): Int =
        try {
            act("ask for the image $src") { runtime.session.request("GET", src) }.judgedStatus()
        } catch (_: BrowserActionException) {
            NO_ANSWER
        }

    /** The status of the answer, or [BOT_CHECKED]: a bot check's `403` says nothing about what stands behind it. */
    private fun HttpProbeResult.judgedStatus(): Int = if (isBotCheck) BOT_CHECKED else status

    private fun withoutFragment(url: String): String = url.substringBefore('#')

    private fun list(text: String?): List<String> =
        text
            .orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    companion object {
        private const val MAX_PAGES_NAMED = 3
        const val LISTS = "lists"
        const val PLURAL = "plural"
        const val REPEATS = "repeats"
        val ALL_CHECKS: List<String> =
            listOf(
                "anchors",
                "images",
                "alt",
                "meta",
                "leaks",
                "totals",
                FORMATS,
                ACCESS,
                PRIVACY,
                PLURAL,
                REPEATS,
                "counts",
                "order",
                "objects",
                "next",
                "outbound",
                "mirrors",
                LISTS,
            )
        private const val FORMATS = "formats"
        private const val ACCESS = "access"
        private const val PRIVACY = "privacy"
        private val LIST_CHECKS = setOf("counts", "order", "objects", "next")
        private const val MIN_PAGE = 3
        private val LIST_WAIT = 1.seconds
        private val HEADING_WAIT = 600.milliseconds
        private val ROWS = listOf("tbody tr", "main li", "li", "article", "[role=listitem]", "[role=row]")

        /** A link to another part of a list. */
        val PAGED = Regex("[?&](page|p|offset|cursor|after)=", RegexOption.IGNORE_CASE)
        private const val LIST_PARTS = 3
        const val DEFAULT_MAX_OUTBOUND = 40
        const val DEFAULT_MAX_MIRRORS = 30

        /** The `hreflang` of the version for every other language: it has no language of its own to say. */
        private const val ANY_LANGUAGE = "x-default"
        private const val NO_ANSWER = -1
        private const val REFUSED_FROM = 400
        private val DEAD = setOf(404, 410)
        private val ANSWERED = 200..299

        /** No status of HTTP: a bot check answered instead of the page. */
        private const val BOT_CHECKED = 1_000
        private val WEB_SCHEMES = setOf("http", "https")
        private const val MAX_LISTED = 10
        private const val ALT_EXAMPLES = 3
    }
}
