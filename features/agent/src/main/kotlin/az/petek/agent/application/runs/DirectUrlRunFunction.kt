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
import az.petek.browser.domain.HttpProbeResult
import az.petek.browser.domain.LinkFact
import az.petek.browser.domain.isBotCheck
import az.petek.core.model.PathSegments
import az.petek.evidence.domain.NOT_JUDGED

/**
 * `direct_url`: a tester opens the address of an object that is not theirs (`path`, usually `/notes/{event.x.id}`)
 * straight from the address bar, as someone guessing URLs would (docs/PLAN.md Faza 13). Passes when the site refuses:
 * the page answers 401, 403 or 404, sends the tester to another page, or does not show the object's `text` (its
 * title, when given). Fails with `access_not_refused` when the object is shown, with the page's screenshot.
 *
 * An object the site itself offers this tester is nobody's secret: when the home page, a page it names or one above the
 * object's address links to it, or its list shows only a part, there is nothing to judge. A bot check has refused nobody.
 */
internal class DirectUrlRunFunction(
    private val engine: RunEngine,
) : RunFunction {
    override val name: String = RunFunctions.DIRECT_URL

    override suspend fun execute(
        runtime: AgentRuntime,
        args: Map<String, String>,
        step: StepContext,
    ): ActionOutcome =
        engine.execute(name, runtime, step) {
            val path =
                args["path"]?.trim()?.takeIf { it.startsWith("/") }
                    ?: throw RunFailure(FailureReason.MISSING_PREREQUISITE, "direct_url needs a path argument starting with '/'")
            val text = args["text"]?.trim()?.ifEmpty { null }
            var answer = ask(path)
            if (answer.isBotCheck) {
                // Waited out in the browser, as a visitor does.
                openUrl(path)
                answer = ask(path)
                if (answer.isBotCheck) return@execute notJudged("$path stands behind a bot check")
            }
            val status = answer.status
            if (status in REFUSED) return@execute succeeded("$path answered $status: refused.")
            openUrl(path)
            val landed = currentUrl()
            val shown = if (text != null) runtime.session.isTextVisible(text) else status in SUCCESS
            if (!shown || !landed.contains(path.substringBefore('?'))) {
                return@execute succeeded("$path was not shown to ${runtime.identity.agentId} (answered $status, now on $landed).")
            }
            offered(path, landed, text)?.let { return@execute notJudged(it) }
            openUrl(path)
            captureScreenshot()
            failed(
                FailureReason.ACCESS_NOT_REFUSED,
                "$path showed ${text?.let {
                    "'$it'"
                } ?: "the object"} to ${runtime.identity.agentId}, who does not own it (answered $status).",
            )
        }

    private fun notJudged(why: String) = succeeded("$NOT_JUDGED whether the object is kept from others: $why.")

    private suspend fun RunTrace.ask(path: String): HttpProbeResult =
        probe("GET $path as ${runtime.identity.agentId}", { runtime.session.request("GET", path) }) { true }

    /** Where the site itself offers this tester the object at [address], or a list too long to tell; null when nowhere. */
    private suspend fun RunTrace.offered(
        path: String,
        address: String,
        text: String?,
    ): String? {
        val wanted = placeOf(address)
        val kind = PathSegments.generalize(ShownList.pathOf(address), "*")
        val above =
            generateSequence(
                path.substringBefore('?').trimEnd('/'),
            ) { it.substringBeforeLast('/') }.drop(1).takeWhile { it.isNotEmpty() }
        val pages = ArrayDeque(listOf(HOME) + above)
        val seen = mutableSetOf<String>()
        while (pages.isNotEmpty() && seen.size < MAX_PAGES) {
            val page = pages.removeFirst()
            if (placeOf(page) == wanted || !seen.add(placeOf(page)) || !opensOrSkips(page)) continue
            val here = currentUrl()
            val links = act("read the links of $page") { runtime.session.pageFacts() }?.links.orEmpty()
            if (placeOf(here) == wanted) continue
            if (links.any { placeOf(it.url) == wanted }) return "$page links to it for ${runtime.identity.agentId} too"
            val alike = links.any { PathSegments.generalize(ShownList.pathOf(it.url), "*") == kind }
            val partial =
                links.any { PageChecksRunFunction.PAGED.containsMatchIn(it.url) } || runtime.session.rowsWith(text ?: path)?.partial == true
            if (alike && partial) return "the list on $page shows only a part"
            if (page == HOME) pages += links.filter { leadsOn(it, here) }.map { it.url }
        }
        return null
    }

    /** A page of the site itself that is no object, and nothing that ends the session. */
    private fun leadsOn(
        link: LinkFact,
        here: String,
    ): Boolean {
        val path = ShownList.pathOf(link.url)
        return ShownList.sameHost(link.url, here) && PathSegments.generalize(path, "*") == path &&
            !SiteWords.SIGN_OUT.containsMatchIn(link.text) && !ACTS.containsMatchIn(link.url)
    }

    /** The path of [url] with its query: `/note?id=7` is an object of its own. */
    private fun placeOf(url: String): String =
        ShownList.pathOf(url) + url.substringBefore('#').substringAfter('?', "").let { if (it.isEmpty()) "" else "?$it" }

    private companion object {
        const val HOME = "/"
        const val MAX_PAGES = 8
        val ACTS = Regex("log-?_?out|sign-?_?out|log-?_?off|delete|remove|destroy|unsubscribe|archive|cancel", RegexOption.IGNORE_CASE)
        val REFUSED = setOf(401, 403, 404)
        val SUCCESS = 200..299
    }
}
