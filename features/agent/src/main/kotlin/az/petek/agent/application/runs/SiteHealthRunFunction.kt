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
import az.petek.browser.domain.LayerFact
import az.petek.browser.domain.SlowResponse
import az.petek.browser.domain.isBotCheck
import az.petek.campaign.domain.FlowNames
import az.petek.core.model.RegistrationMode
import az.petek.evidence.domain.PAGE_MESSAGE_ACTION
import az.petek.evidence.domain.PageMessage
import az.petek.evidence.domain.PageProblems
import az.petek.evidence.domain.StepStatus
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * `site_health`: blind checks that need no knowledge of the site (docs/PLAN.md Faza 13), decided by code from what the
 * browser saw. For every page of `pages` (path keys or `/paths`, comma-separated; default `home`) it runs the `checks`
 * asked (comma-separated; default: all but `look`):
 *
 * - `links`: every link of the page that stays on the site answers below 400 (up to `max_links`, default 30);
 * - `console`: no `console.error` or uncaught exception, and no request to the site failed (4xx/5xx or no answer);
 * - `slow`: no request to the site took `slow_ms` (default 3000) or more;
 * - `back`: after following the page's first link, the back button returns to the page;
 * - `mobile`: at `width` (default 375) × 812 the page is not wider than the screen (a phone's job also asks at 320, the
 *   width of a page zoomed in), and no button on it lies under something fixed to the screen wherever the page is scrolled,
 *   and on a phone no button, link or field lies under another one, no two texts lie over each other, no text is cut off
 *   without a sign or down to three letters and no menu or dialog the page opens begins outside the screen, a moment later
 *   either; a page without a viewport tag that breaks any of this is told once for the missing tag alone;
 * - `session`: with the cookies gone (an expired session) the page no longer shows the signed-in user; the tester then
 *   signs in again with the `login` flow. Visitors and signed-out testers skip it;
 * - `perf`: how fast the page became usable, as the browser timed it (first byte, DOM ready, load, largest contentful
 *   paint, layout shift), is recorded per page and screen ([az.petek.evidence.domain.PageTimingRecord]). It never fails
 *   the step: `petek compare` sets it against an earlier release (the regression baseline, Faza 14);
 * - `look`: how the page looks on the job's screen, taken by code for comparing releases (docs/adr/0014): settled, at
 *   the top, down to `look_max_height`, loaded `look_loads` times ([LookRequests]), kept as visual frames and a
 *   [az.petek.evidence.domain.PageLookRecord]. The owner's `target_profile.visual.mask`, the step's `look_mask` and the
 *   run's own texts ([RunTexts]) are not compared. Only asked for by name, and it never fails the step: a look the
 *   browser cannot take, or whose frames cannot be kept, is a skipped sub-action. At most [PageShare.MAX_LOOKS_PER_JOB]
 *   testers look at one page on one screen.
 *
 * With `share: work` the step's testers split the pages and devices between them (each job a page on a phone, tablet
 * or desktop), with `share: pages` the pages, and with `share: links` each checks every page but asks about only its
 * share of the links ([PageShare]).
 *
 * Every problem is listed in the outcome (`unhealthy_page`), each once per job. What the browser said (a console error, a
 * failed request) is one problem however many pages repeat it, listed last with how many they are, and kept with all its
 * pages for the judge, who joins the testers' ([PageMessage]). The browser ends on the first page that went wrong, so the step's screenshot shows it.
 * A clean site passes.
 */
internal class SiteHealthRunFunction(
    private val engine: RunEngine,
    private val flows: FlowRunner,
) : RunFunction {
    override val name: String = RunFunctions.SITE_HEALTH

    override suspend fun execute(
        runtime: AgentRuntime,
        args: Map<String, String>,
        step: StepContext,
    ): ActionOutcome =
        engine.execute(name, runtime, step) {
            val checks = list(args["checks"]).ifEmpty { DEFAULT_CHECKS }.toSet()
            val unknown = checks - ALL_CHECKS.toSet()
            if (unknown.isNotEmpty()) {
                throw RunFailure(
                    FailureReason.MISSING_PREREQUISITE,
                    "site_health knows ${ALL_CHECKS.joinToString()}, not ${unknown.joinToString()}",
                )
            }
            PageShare.problem(args)?.let { throw RunFailure(FailureReason.MISSING_PREREQUISITE, "site_health: $it") }
            val lookRequest =
                if (LOOK in checks) {
                    LookRequests.problem(runtime.target, args)?.let {
                        throw RunFailure(FailureReason.MISSING_PREREQUISITE, "site_health: $it")
                    }
                    LookRequests.of(runtime, args)
                } else {
                    null
                }
            val jobs = PageShare.jobs(list(args["pages"]).ifEmpty { listOf("home") }, args, step.share)
            val slow = (args["slow_ms"]?.toLongOrNull() ?: DEFAULT_SLOW_MS).milliseconds
            val width = args["width"]?.toIntOrNull() ?: DEFAULT_WIDTH
            val maxLinks = args["max_links"]?.toIntOrNull() ?: DEFAULT_MAX_LINKS
            val problems = mutableListOf<String>()
            // What the browser said, by message: every page may repeat it, and it is one problem all the same.
            val messages = LinkedHashMap<String, PageMessage>()
            // A menu of the header is opened on every page and is one problem all the same.
            val layers = mutableSetOf<String>()
            val session = runtime.session
            val screens = Screens(this)
            var firstFailing: PageShare.Job? = null
            var looks = 0
            var looksMissed = 0
            val signedOut = mutableListOf<String>()
            try {
                for (job in jobs) {
                    screens.show(job.device)
                    val ref = job.page
                    val path = addressOf(ref)
                    val where = job.where(path)
                    val since = now()
                    val before = problems.size
                    var saidWrong = false
                    if (!opens(ref)) continue
                    // The sign-in page is not the page asked for: what it says and lacks is no finding about that one.
                    if (hasSignedIn() && !samePath(pathOf(currentUrl()), path) && isSignIn()) {
                        note("check $path", StepStatus.SKIPPED, "it led to the sign-in page: the tester is signed out")
                        signedOut += where
                        continue
                    }
                    // Read before the other checks: following a link and coming back would time that return instead.
                    if ("perf" in checks) timing(path, job.device?.key)
                    // After the timing (a reload would time itself) and before any link is followed: the page as it opened.
                    if (lookRequest != null && job.lookRound < PageShare.MAX_LOOKS_PER_JOB) {
                        val opened = pathOf(currentUrl())
                        if (look(path, job.device?.key, lookRequest) != null) {
                            looks++
                        } else {
                            looksMissed++
                            // A look the page left (a redirect on its reload) leaves the browser elsewhere: back to the page.
                            if (!samePath(pathOf(currentUrl()), opened)) open(ref)
                        }
                    }
                    val links =
                        if ("links" in checks ||
                            "back" in checks
                        ) {
                            act("read the links of $path") { session.links() }
                        } else {
                            emptyList()
                        }
                    if ("links" in checks && job.asksLinks) {
                        // Only paths on the site itself: links() never gives another origin, and a full URL is not followed.
                        val own = links.filter { it.startsWith("/") && !it.startsWith("//") }.take(maxLinks)
                        PageShare.links(own, args, step.share).forEach { link ->
                            val answer = probe("check link $link", { session.request("GET", link) }) { it.status < BROKEN || it.isBotCheck }
                            // A bot check answers for the site, and says nothing about the page behind it.
                            val broken = answer.status >= BROKEN && !answer.isBotCheck
                            if (broken) problems += "$path links to $link, which answers ${answer.status}"
                        }
                    }
                    if ("back" in checks) {
                        // Where the browser really is: the site may have redirected the page (`/docs` to `/docs/`).
                        val landed = pathOf(currentUrl())
                        links.firstOrNull { !samePath(pathOf(it), landed) }?.let { next -> checkBack(landed, next, where, problems) }
                    }
                    if ("mobile" in checks) problems += widthProblems(job, path, where, width, layers)
                    val health = act("read what the page reported") { session.health(pageSince(since), slow) }
                    // Once each: a look's reload repeats what the first load reported.
                    if ("console" in checks) {
                        val said =
                            health.consoleErrors.map { PageMessage("console error", oneLine(it), listOf(where)) } +
                                health.failedRequests.map { PageMessage("request failed", oneLine(it), listOf(where)) }
                        said.forEach { new -> messages[new.key] = PageMessage.joined(listOfNotNull(messages[new.key], new)).single() }
                        saidWrong = said.isNotEmpty()
                    }
                    if ("slow" in checks) {
                        health.slowResponses
                            .groupBy { it.method to it.path }
                            .map { (_, same) -> same.maxBy(SlowResponse::millis) }
                            .forEach { problems += "$where: ${it.describe()}" }
                    }
                    // After what the page said was read: a request held back here fails by the tester's own doing.
                    if ("mobile" in checks) checkMenus(job, path, where, width, problems, layers)
                    if ((problems.size > before || saidWrong) && firstFailing == null) firstFailing = job
                }
                if ("session" in checks) checkSessionExpiry(jobs.first().page, problems)
                // Last: the judge makes findings of their own of them and keeps the problems before them.
                messages.values.forEach { message ->
                    problems += message.said()
                    message.details(MAX_KEPT).forEach { note(PAGE_MESSAGE_ACTION, StepStatus.SKIPPED, it) }
                }
                val looked =
                    when {
                        lookRequest == null -> ""
                        looksMissed == 0 -> " Kept $looks look(s)."
                        else -> " Kept $looks look(s); $looksMissed could not be taken or kept."
                    }
                if (problems.isEmpty() && signedOut.isNotEmpty()) {
                    couldNotJudge(
                        "${signedOut.size} of ${jobs.size} page(s)",
                        "they led to the sign-in page, as the tester is signed out: ${signedOut.take(MAX_LISTED).joinToString()}.",
                    )
                } else if (problems.isEmpty()) {
                    succeeded("Checked ${jobs.size} page(s) for ${checks.sorted().joinToString()}: nothing wrong.$looked")
                } else {
                    // The step's evidence is the page the browser ends on: the first page that went wrong, on its screen.
                    firstFailing?.takeIf { it != jobs.last() }?.let { job ->
                        screens.show(job.device)
                        open(job.page)
                    }
                    captureScreenshot()
                    noteProblems(problems)
                    failed(FailureReason.UNHEALTHY_PAGE, PageProblems.said(problems.size, problems.take(MAX_LISTED)))
                }
            } finally {
                screens.restore()
            }
        }

    private suspend fun RunTrace.isSignIn(): Boolean = SIGN_IN_PAGE.containsMatchIn(pathOf(currentUrl())) && !signedIn()

    /**
     * What [checkWidth] finds; one problem, told once per step, for a site without a viewport tag: a phone lays such a page out as
     * wide as a desktop's and shows it shrunk, so nothing measured in a narrow window is true there. [told] is the step's.
     */
    private suspend fun RunTrace.widthProblems(
        job: PageShare.Job,
        path: String,
        where: String,
        width: Int,
        told: MutableSet<String>,
    ): List<String> {
        val found = mutableListOf<String>()
        checkWidth(job, path, where, width, found)
        if (found.isEmpty() || runtime.session.pageFacts()?.sizedForPhones != false) return found
        return listOf("$where has no viewport tag, so a phone shows it as wide as on a desktop and shrunk").filter { told.add(NO_VIEWPORT) }
    }

    /** The page's width on a phone or tablet: at the job's device, or at `width` without one; a desktop is not measured. */
    private suspend fun RunTrace.checkWidth(
        job: PageShare.Job,
        path: String,
        where: String,
        width: Int,
        problems: MutableList<String>,
    ) {
        val device = job.device
        if (device == Device.DESKTOP) return
        val screen = device?.width ?: width
        val overflow = act("measure $path at ${screen}px") { runtime.session.horizontalOverflow(screen, device?.height ?: PHONE_HEIGHT) }
        if (overflow != null && overflow > TOLERANCE_PX) {
            problems += "$where is $overflow px wider than a ${screen}px screen"
        } else if (overflow != null && device == Device.PHONE) {
            // A zoomed-in page and the smallest phones have this width; nobody should have to scroll it sideways either.
            val narrow = act("measure $path at ${NARROWEST}px") { runtime.session.horizontalOverflow(NARROWEST, device.height) } ?: 0
            if (narrow > TOLERANCE_PX) problems += "$where is $narrow px wider than a ${NARROWEST}px screen"
        }
        // A job of a device is on its screen already; without one the page is looked at on a phone and put back.
        val own = if (device == null) runtime.session.resizeViewport(screen, PHONE_HEIGHT) else null
        try {
            val facts = act("look for covered buttons on $path") { runtime.session.pageFacts() } ?: return
            facts.coveredButtons.forEach {
                problems += "$where: the button '$it' lies under something else on a ${screen}px screen and cannot be pressed"
            }
            if (facts.overlaps.isEmpty() && facts.textOverlaps.isEmpty() && facts.clippedTexts.isEmpty()) return
            // A layout still moving into place passes through such states: only what stays so is told.
            delay(STAYS)
            val stayed = act("look for covered buttons on $path again") { runtime.session.pageFacts() } ?: return
            facts.overlaps.filter { it in stayed.overlaps }.forEach {
                problems += "$where: '${it.name}' lies under '${it.over}' on a ${screen}px screen and cannot be pressed"
            }
            // The rows of a list are laid out alike, so what lies over the same text in several of them is one problem.
            val lying = facts.textOverlaps.filter { it in stayed.textOverlaps }.toMutableList()
            while (lying.isNotEmpty()) {
                val one = lying.removeFirst()
                val alike = lying.filter { it.name == one.name || it.over == one.over }
                lying -= alike.toSet()
                val more = if (alike.isEmpty()) "" else ", and so in ${alike.size} more places"
                problems += "$where: the texts '${one.name}' and '${one.over}' lie over each other on a ${screen}px screen$more"
            }
            // One problem a page and screen, however many texts: they are mostly cut off by the same box. A problem is kept
            // short, as the reports leave out one they have to cut, so the texts are named whole in a record of their own.
            val cut = facts.clippedTexts.filter { it in stayed.clippedTexts }
            if (cut.isNotEmpty()) {
                val first = cut.first().let { if (it.length > MAX_CUT_TEXT) it.take(MAX_CUT_TEXT).trimEnd() + "..." else it }
                val which = if (cut.size == 1) "'$first' is" else "'$first' and ${cut.size - 1} more text(s) are"
                note("texts cut off on $where at ${screen}px", StepStatus.SKIPPED, cut.joinToString("; ") { "'$it'" })
                problems += "$where: $which cut off on a ${screen}px screen, with no way to see the rest"
            }
        } finally {
            own?.let { runtime.session.resizeViewport(it.width, it.height) }
        }
    }

    /** Menus and dialogs of the page that open outside the screen of a phone or a tablet, each told once per step. */
    private suspend fun RunTrace.checkMenus(
        job: PageShare.Job,
        path: String,
        where: String,
        width: Int,
        problems: MutableList<String>,
        layers: MutableSet<String>,
    ) {
        val device = job.device
        if (device == Device.DESKTOP) return
        val screen = device?.width ?: width
        val own = if (device == null) runtime.session.resizeViewport(screen, PHONE_HEIGHT) else null
        try {
            for (layer in openedOutside(path)) {
                val words = "what '${layer.name}' opens begins ${layer.px} px outside a ${screen}px screen (${layer.side})"
                if (layers.add("${layer.name} ${layer.side} $screen")) problems += "$where: $words"
            }
        } finally {
            own?.let { runtime.session.resizeViewport(it.width, it.height) }
        }
    }

    /** Opens the page's menus and dialogs with nothing let out that writes, each time twice before it is told. */
    private suspend fun RunTrace.openedOutside(path: String): List<LayerFact> {
        val session = runtime.session
        if (!act("let the page change nothing on the site") { session.holdWrites() }) return emptyList()
        return try {
            val first = act("open the menus of $path") { session.layersOutside() }
            if (first.isEmpty()) return emptyList()
            val again = act("open the menus of $path again") { session.layersOutside() }
            first.filter { it in again }
        } finally {
            // What the page puts off for a moment must not go out once writes are let through again.
            withContext(NonCancellable) {
                try {
                    session.reload()
                } catch (e: BrowserActionException) {
                    note("the page was not loaded again after its menus were opened", StepStatus.SKIPPED, e.message)
                    withTimeoutOrNull(LEAVING) { session.navigate("about:blank") }
                } finally {
                    session.releaseWrites()
                }
            }
        }
    }

    private suspend fun RunTrace.checkBack(
        path: String,
        next: String,
        where: String,
        problems: MutableList<String>,
    ) {
        openUrl(next)
        val went = act("press the back button") { runtime.session.goBack() }
        val back = pathOf(currentUrl())
        val on = where.removePrefix(path)
        if (went && !samePath(back, path)) problems += "the back button from $next$on leads to $back, not $path"
        if (!went) problems += "the back button from $next$on did nothing"
    }

    private suspend fun RunTrace.checkSessionExpiry(
        ref: String,
        problems: MutableList<String>,
    ) {
        val identity = runtime.identity
        if (identity.registration == RegistrationMode.GUEST || !isVisible(TargetFlows.USER_NAME)) {
            note("session expiry skipped: not signed in", StepStatus.PASSED)
            return
        }
        act("forget the session's cookies") { runtime.session.clearCookies() }
        open(ref)
        if (isVisible(TargetFlows.USER_NAME)) {
            problems += "${runtime.target.resolvePath(ref)} still shows the signed-in user after the session's cookies were cleared"
            return
        }
        flows.run(this, FlowNames.LOGIN, FlowProgress(), FailureReason.LOGIN_FAILED)
    }

    private fun oneLine(text: String): String = text.replace(SPACES, " ").trim()

    private fun list(text: String?): List<String> =
        text
            .orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    /** One page, whether or not the address ends with a slash (`/docs` and `/docs/`). */
    private fun samePath(
        a: String,
        b: String,
    ): Boolean = a.trimEnd('/') == b.trimEnd('/')

    private fun pathOf(url: String): String =
        runCatching { URI(url).rawPath }.getOrNull()?.ifEmpty { "/" }
            ?: url.substringBefore('?')

    companion object {
        const val LOOK = "look"
        private val SIGN_IN_PAGE = Regex("(?:log|sign)[-_]?(?:in|on)(?!\\p{L})|/auth(?!\\p{L})|giris|daxil|vhod", RegexOption.IGNORE_CASE)
        val ALL_CHECKS: List<String> = listOf("links", "console", "slow", "back", "mobile", "session", "perf", LOOK)

        /** The checks of a step that names none: a look is taken only when asked for. */
        val DEFAULT_CHECKS: List<String> = ALL_CHECKS - LOOK
        const val DEFAULT_SLOW_MS = 3_000L
        const val DEFAULT_WIDTH = 375
        const val DEFAULT_MAX_LINKS = 30
        private const val PHONE_HEIGHT = 812
        private const val NO_VIEWPORT = "no viewport tag"
        private const val NARROWEST = 320
        private val LEAVING = 10.seconds
        private const val TOLERANCE_PX = 1
        private val STAYS = 1.seconds
        private const val BROKEN = 400
        private const val MAX_LISTED = 15
        private const val MAX_CUT_TEXT = 30

        /** Shorter than the longest detail a step record keeps, so no page of a message is cut off. */
        private const val MAX_KEPT = 1_800
        private val SPACES = Regex("\\s+")
    }
}
