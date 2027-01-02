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

import az.petek.agent.domain.ActionOutcome
import az.petek.agent.domain.FailureReason
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserContextLostException
import az.petek.browser.domain.ClosedPageException
import az.petek.browser.domain.WordMatching
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

private val logger = KotlinLogging.logger {}

/**
 * One run of `build_checks` ([BuildChecksRunFunction]): builds things of its own with one button, uses each ([OwnName], [OwnFields],
 * [OwnWorkRemoval]) and compares what the site shows after it was opened anew. Every difference is seen twice before it counts.
 */
internal class BuildCheck(
    private val trace: RunTrace,
    private val page: String,
    button: String,
    /** What the owner asked about: a kind of that name is built first. */
    private val about: String?,
    private val budget: Duration,
) {
    private val maker = OwnWorkMaker(trace, page, button)
    private val findings = RecordFindings(trace, page)
    private val start = trace.now().wall
    private val notBuilt = mutableListOf<String>()
    private var built = 0

    suspend fun run(): ActionOutcome {
        try {
            val kinds = maker.kinds().sortedByDescending(::askedFor)
            kinds.drop(MOST_KINDS).takeIf { it.isNotEmpty() }?.let { more ->
                findings.untried += "building ${more.joinToString { "'$it'" }}"
            }
            for (kind in kinds.take(MOST_KINDS).ifEmpty { listOf(null) }) {
                if (late()) {
                    findings.untried += "building ${kind?.let { "'$it'" } ?: "it"}"
                    continue
                }
                val work = build(kind) ?: continue
                built++
                follow(work)
            }
        } catch (e: RunFailure) {
            // The button may be gone once the first thing is built, or somebody asks for proof of a person: what was seen until then stays seen.
            if (findings.judged == 0) throw e
            findings.untried += "the rest (${e.message.orEmpty()})"
        }
        if (built == 0) return findings.outcome("nothing could be built with it: ${notBuilt.joinToString("; ")}")
        findings.untried += notBuilt
        return findings.outcome(null)
    }

    /** How many of the words the owner asked with [kind] is called by. */
    private fun askedFor(kind: String): Int =
        about.orEmpty().split(',').map(String::trim).filter(String::isNotEmpty).count { word ->
            WordMatching.containsStem(kind, listOf(word)) || WordMatching.containsStem(word, listOf(kind))
        }

    private suspend fun build(kind: String?): OwnWork? {
        val said = kind?.let { "'$it'" } ?: "it"
        repeat(2) { attempt ->
            val result =
                try {
                    maker.make(kind)
                } catch (e: BrowserContextLostException) {
                    throw e
                } catch (e: ClosedPageException) {
                    OwnWorkMaker.Built.Not(e.message.orEmpty())
                } catch (e: BrowserActionException) {
                    // A button that went away or lies under something: what cannot be pressed is not built.
                    OwnWorkMaker.Built.Not(firstLine(e))
                }
            when (result) {
                is OwnWorkMaker.Built.Made -> {
                    findings.judged++
                    return result.work
                }

                is OwnWorkMaker.Built.Not -> {
                    if (result.broke && attempt == 0) return@repeat
                    if (result.broke) {
                        findings.judged++
                        findings.found(FailureReason.UNHEALTHY_PAGE, "making $said broke the site twice: ${result.why}")
                    }
                    notBuilt += "$said (${result.why})"
                    return null
                }
            }
        }
        return null
    }

    private suspend fun follow(work: OwnWork) {
        val used =
            try {
                trace.onlyOwn(work) { guard -> use(work, guard) }
            } catch (e: BrowserContextLostException) {
                throw e
            } catch (e: BrowserActionException) {
                logger.debug { "${work.kind} could not be opened: ${e.message}" }
                false
            }
        if (!used) findings.untried += "using and deleting ${work.kind} (its page could not be kept from changing something else)"
    }

    private suspend fun use(
        work: OwnWork,
        guard: OwnGuard,
    ) {
        val name = OwnName(trace, work, guard, findings, maker::name)
        var renames = false
        part("renaming ${work.kind}") { renames = name.renamed() }
        if (renames) {
            part("Escape in the name of ${work.kind}") { name.escaped() }
            part("a name of blanks for ${work.kind}") { name.blanked() }
        } else {
            findings.untried += "Escape and blanks in the name of ${work.kind} (it could not be renamed)"
        }
        part("the fields of ${work.kind}") { OwnFields(trace, work, guard, findings, ::late, maker::name).check() }
        part("deleting ${work.kind}") { OwnWorkRemoval(trace, work, guard, findings).check() }
    }

    private suspend fun late(): Boolean = (trace.now().wall.toEpochMilli() - start.toEpochMilli()).milliseconds > budget

    private suspend fun part(
        name: String,
        check: suspend () -> Unit,
    ) {
        if (late()) {
            findings.untried += name
            return
        }
        try {
            check()
        } catch (e: BrowserContextLostException) {
            throw e
        } catch (e: BrowserActionException) {
            findings.untried += "$name (${firstLine(e)})"
        }
    }

    private companion object {
        const val MOST_KINDS = 3
    }
}

/** As much of what the browser says went wrong as a result quotes. */
internal fun firstLine(e: BrowserActionException): String =
    e.message
        .orEmpty()
        .lineSequence()
        .first()
        .take(MAX_SAID)

private const val MAX_SAID = 120
