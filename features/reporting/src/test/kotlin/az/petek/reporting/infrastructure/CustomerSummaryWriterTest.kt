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

package az.petek.reporting.infrastructure

import az.petek.evidence.domain.FindingClass
import az.petek.reporting.ReportTestData
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test

class CustomerSummaryWriterTest {
    private val missing = "has no description (meta description)"

    private fun check(
        agent: String,
        saw: String,
        step: String = "public-content",
    ) = ReportTestData.finding("fnd_$agent$step", step, agent, FindingClass.SITE_CHECK, b = saw, c = null, note = "unhealthy_page")

    private val checks =
        listOf(
            check("a05", "unhealthy_page: 1 problem(s): /register (tablet) $missing"),
            check("a03", "unhealthy_page: 2 problem(s): /login (desktop) $missing; /join (tablet) $missing"),
            check("a02", "unhealthy_page: 2 problem(s): /login (tablet) $missing; /join (phone) $missing"),
            check("a01", "unhealthy_page: 2 problem(s): /login (phone) $missing; /register (desktop) $missing"),
            check("a04", "unhealthy_page: 2 problem(s): /register (phone) $missing; /join (desktop) $missing"),
            check("a01", "unhealthy_page: 1 problem(s): /company (phone) is 268 px wider than a 375px screen", step = "admin-pages"),
        )

    private fun items(html: String): Int = Regex("<li>").findAll(html).count()

    @Test
    fun `six findings of site checks are four problems, each said once with its screens`() {
        val model = SampleReport.model().copy(findings = checks)

        val az = CustomerSummaryWriter().render(model)
        val en = CustomerSummaryWriter(english = true).render(model)

        items(az) shouldBe 4
        az shouldContain "4 problem tapıldı"
        az shouldContain "Saytda düzəldilməli (4)"
        az shouldContain "<li>/company səhifəsində (telefon): is 268 px wider than a 375px screen</li>"
        az shouldContain "<li>/login səhifəsində (telefon, planşet, kompüter): $missing (3 tester gördü)</li>"
        az shouldNotContain "addımında kodun yoxlaması"
        items(en) shouldBe 4
        en shouldContain "<li>On /company (phone): is 268 px wider than a 375px screen</li>"
        en shouldContain "<li>On /login (phone, tablet, desktop): $missing (seen by 3 testers)</li>"
    }

    @Test
    fun `other findings keep their sentence beside the site problems of their shelf`() {
        val model =
            SampleReport.model().copy(findings = checks.take(1) + ReportTestData.finding("fnd_d", "read", "a09", FindingClass.DELIVERY_UI))

        val az = CustomerSummaryWriter().render(model)

        az shouldContain "Saytda düzəldilməli (2)"
        az shouldContain "„read“ addımında dəyişiklik saxlanıldı, amma istifadəçilər onu ekranda görmədi."
        az shouldContain "<li>/register səhifəsində (planşet): $missing</li>"
    }

    @Test
    fun `a cut text is said under the list`() {
        val cut = check("a01", "unhealthy_page: 3 problem(s): / (phone) $missing; /tickets (phone) has no desc…")

        val az = CustomerSummaryWriter().render(SampleReport.model().copy(findings = listOf(cut)))

        items(az) shouldBe 1
        az shouldContain "Siyahı tam olmaya bilər"
        CustomerSummaryWriter().render(SampleReport.model().copy(findings = checks)) shouldNotContain "Siyahı tam olmaya bilər"
    }

    @Test
    fun `what passed is said after the verdict, and left out when there is nothing to say`() {
        val model = SampleReport.model()
        val quiet = model.copy(summary = model.summary.copy(assertionsPassed = 0), latency = emptyList())

        val az = CustomerSummaryWriter().render(model.copy(summary = model.summary.copy(assertionsPassed = 13)))
        val en = CustomerSummaryWriter(english = true).render(model)

        az shouldContain "<p class=\"passed\">13 yoxlama keçdi. Real-time: 1 hadisədən 0-i bütün alıcılarına çatdı (ən gec 2210 ms).</p>"
        en shouldContain "<p class=\"passed\">88 checks passed. Real-time: 0 of 1 events reached all their receivers (slowest 2210 ms).</p>"
        CustomerSummaryWriter().render(quiet) shouldNotContain "class=\"passed\""
    }
}
