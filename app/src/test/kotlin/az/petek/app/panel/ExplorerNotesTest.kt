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

package az.petek.app.panel

import az.petek.core.ids.FindingId
import az.petek.explorer.domain.ExplorationFinding
import az.petek.explorer.domain.FindingKind
import az.petek.explorer.domain.Severity
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

class ExplorerNotesTest {
    private fun finding(
        kind: FindingKind,
        severity: Severity,
        page: String,
        detail: String,
    ) = ExplorationFinding(FindingId("fnd_$page"), kind, severity, "https://site.test$page", detail, "anonymous", emptyList())

    @Test
    fun `the same thing on many pages is one line that names the first ones, the grave things first`() {
        val wide = (1..5).map { finding(FindingKind.MOBILE_OVERFLOW, Severity.LOW, "/p$it", "The page is ${it * 10} px too wide") }
        val dead = finding(FindingKind.BROKEN_LINK, Severity.HIGH, "", "/gone  answers\n404")

        ExplorerNotes.lines(wide + dead) shouldContainExactly
            listOf(
                "Qırıq keçid (/): /gone answers 404",
                "Mobil ekrana sığmır (/p1, /p2, /p3 və daha 2 səhifə): The page is 10 px too wide",
            )
    }

    @Test
    fun `a message many pages repeat is one line with how many, and answers of two kinds stay two lines`() {
        fun failed(
            request: String,
            page: String,
            others: List<String> = emptyList(),
        ) = finding(FindingKind.FAILED_REQUEST, Severity.MEDIUM, page, request)
            .copy(otherPages = others.map { "https://site.test$it" })

        ExplorerNotes.lines(
            listOf(failed("GET /api/me -> 403", "/a", listOf("/b", "/c", "/d", "/e")), failed("GET /api/me -> 500", "/a")),
        ) shouldContainExactly
            listOf(
                "Uğursuz sorğu (/a, /b, /c və daha 2 səhifə): GET /api/me -> 403",
                "Uğursuz sorğu (/a): GET /api/me -> 500",
            )
    }

    @Test
    fun `a site with very many faults gives a list that says how many it leaves out`() {
        val many = (1..40).map { finding(FindingKind.BROKEN_LINK, Severity.LOW, "/", "/gone-${"x".repeat(it)} answers 404") }

        val lines = ExplorerNotes.lines(many)

        lines shouldHaveSize 31
        lines.last() shouldContain "Daha 10 qeyd"
    }
}
