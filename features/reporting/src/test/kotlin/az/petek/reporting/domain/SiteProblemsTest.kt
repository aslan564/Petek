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
import az.petek.reporting.ReportTestData
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class SiteProblemsTest {
    private fun check(
        agent: String,
        saw: String,
        step: String = "public-content",
    ) = ReportTestData.finding(
        "fnd_$agent$step",
        step,
        agent,
        FindingClass.SITE_CHECK,
        b = saw,
        c = null,
        note = "The site failed a check that code made on what the browser saw (unhealthy_page).",
    )

    private val missing = "has no description (meta description)"

    @Test
    fun `what five testers saw on three screens is one problem per page`() {
        val problems =
            SiteProblems.of(
                listOf(
                    check("a05", "unhealthy_page: 1 problem(s): /register (tablet) $missing"),
                    check("a03", "unhealthy_page: 2 problem(s): /login (desktop) $missing; /join (tablet) $missing"),
                    check("a02", "unhealthy_page: 2 problem(s): /login (tablet) $missing; /join (phone) $missing"),
                    check("a01", "unhealthy_page: 2 problem(s): /login (phone) $missing; /register (desktop) $missing"),
                    check("a04", "unhealthy_page: 2 problem(s): /register (phone) $missing; /join (desktop) $missing"),
                ),
            )

        problems.map { it.page } shouldContainExactly listOf("/register", "/login", "/join")
        problems.forEach {
            it.text shouldBe missing
            it.devices shouldContainExactly listOf("phone", "tablet", "desktop")
            it.testers shouldBe 3
            it.steps shouldContainExactly listOf("public-content")
        }
    }

    @Test
    fun `a problem seen in two steps names both, and a problem without a screen keeps its page`() {
        val problems =
            SiteProblems.of(
                listOf(
                    check("a01", "unhealthy_page: 1 problem(s): / is 12 px wider than a 375px screen", step = "mobile"),
                    check("a02", "unhealthy_page: 1 problem(s): / is 12 px wider than a 375px screen", step = "admin-pages"),
                ),
            )

        problems shouldContainExactly
            listOf(SiteProblem("/", "is 12 px wider than a 375px screen", emptyList(), 2, listOf("mobile", "admin-pages")))
    }

    @Test
    fun `a text that was cut loses its last problem and says so`() {
        val cut = listOf(check("a01", "unhealthy_page: 3 problem(s): / (phone) $missing; /tickets (phone) has no desc…"))

        SiteProblems.of(cut).map { it.page } shouldContainExactly listOf("/")
        SiteProblems.truncated(cut) shouldBe true
        SiteProblems.truncated(listOf(check("a01", "unhealthy_page: 1 problem(s): / (phone) $missing"))) shouldBe false
    }

    @Test
    fun `a problem that names no page is kept whole`() {
        val problems = SiteProblems.of(listOf(check("a01", "unhealthy_page: 1 problem(s): two pages share the title \"Home\"")))

        problems shouldContainExactly
            listOf(SiteProblem("", "two pages share the title \"Home\"", emptyList(), 1, listOf("public-content")))
    }

    @Test
    fun `findings of other classes are not site problems`() {
        SiteProblems.of(listOf(ReportTestData.finding("fnd_1", "read", "a01", FindingClass.DELIVERY_UI))).shouldBeEmpty()
    }
}
