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

package az.petek.reporting.domain

import az.petek.evidence.domain.FindingClass
import az.petek.evidence.domain.FindingRecord
import az.petek.evidence.domain.PageProblems

/** One thing a site check saw wrong, said once however many testers and screens saw it. */
data class SiteProblem(
    /** The page as the check named it, e.g. `/company`; empty when the problem names no page. */
    val page: String,
    /** The problem without page and screen, e.g. `is 268 px wider than a 375px screen`. */
    val text: String,
    /** The screens it was seen on (`phone`, `tablet`, `desktop`), in that order; empty when none was named. */
    val devices: List<String>,
    /** Distinct testers that saw it. */
    val testers: Int,
    /** Scenario steps it was seen in, in first-seen order. */
    val steps: List<String>,
)

/**
 * The site checks' findings as distinct problems. A site check writes one finding per tester, each listing what that
 * tester saw (`unhealthy_page: 2 problem(s): /login (phone) has …; /join (tablet) has …`), so the same problem comes
 * back once per tester and per screen; here it is one [SiteProblem] with the screens and testers that saw it.
 */
object SiteProblems {
    /** The failure key and problem count a site check writes before what it saw. */
    private val CHECK_PREFIX = Regex("^[a-z_]+:\\s*(\\d+ problem\\(s\\):\\s*)?")
    private val ON_DEVICE = Regex("^(\\S+) \\((phone|tablet|desktop)\\) (.+)$")
    private val ON_PAGE = Regex("^(/\\S*) (.+)$")
    private val DEVICES = listOf("phone", "tablet", "desktop")
    private const val CUT = "…"

    /** The distinct problems of the [FindingClass.SITE_CHECK] findings in [findings]; other findings are ignored. */
    fun of(findings: List<FindingRecord>): List<SiteProblem> {
        val seen = LinkedHashMap<Pair<String, String>, MutableList<Sighting>>()
        findings.filter { it.findingClass == FindingClass.SITE_CHECK }.forEach { finding ->
            fragments(finding).filterNot { it.endsWith(CUT) }.forEach { fragment ->
                val sighting = sighting(fragment, finding)
                seen.getOrPut(sighting.page to sighting.text) { mutableListOf() } += sighting
            }
        }
        return seen.map { (key, sightings) ->
            SiteProblem(
                page = key.first,
                text = key.second,
                devices = DEVICES.filter { device -> sightings.any { it.device == device } },
                testers = sightings.mapNotNull { it.agent }.distinct().size,
                steps = sightings.map { it.step }.distinct(),
            )
        }
    }

    /** True when a site check's text was cut (it ends with an ellipsis), so [of] may miss problems. */
    fun truncated(findings: List<FindingRecord>): Boolean =
        findings.any { finding -> finding.findingClass == FindingClass.SITE_CHECK && fragments(finding).any { it.endsWith(CUT) } }

    /** What a site check saw, in its own words: `unhealthy_page: 1 problem(s): / is …` becomes `/ is …`. */
    fun saw(finding: FindingRecord): String =
        finding.b
            .orEmpty()
            .replace(CHECK_PREFIX, "")
            .ifBlank { finding.note }

    private fun fragments(finding: FindingRecord): List<String> =
        saw(finding)
            .split(PageProblems.SEPARATOR)
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    private fun sighting(
        fragment: String,
        finding: FindingRecord,
    ): Sighting {
        val agent = finding.agentId?.value
        ON_DEVICE.matchEntire(fragment)?.destructured?.let { (page, device, text) ->
            return Sighting(page, text, device, agent, finding.scenarioStep)
        }
        ON_PAGE.matchEntire(fragment)?.destructured?.let { (page, text) ->
            return Sighting(page, text, null, agent, finding.scenarioStep)
        }
        return Sighting("", fragment, null, agent, finding.scenarioStep)
    }

    private class Sighting(
        val page: String,
        val text: String,
        val device: String?,
        val agent: String?,
        val step: String,
    )
}
