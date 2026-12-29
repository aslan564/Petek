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

package az.petek.explorer.domain

import az.petek.browser.domain.PageSnapshot
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Test

class FormTrialsProtocolTest {
    private val page = PageSnapshot("/transfer", "Transfer", emptyList(), "Minimum 10 AZN\nBalance: 1000 AZN\nOld row")
    private val transfer =
        FormModel(
            purpose = "form 'Send'",
            kind = ActionKind.SUBMIT,
            fields =
                listOf(
                    FieldModel("Amount", "amount", "text", true, null, "#amount"),
                    FieldModel("Currency", "cur", "select", false, null, "#cur", listOf("AZN", "EUR")),
                ),
            submitSelector = "#send",
            method = "POST",
            actionPath = "/transfers",
            provenance = Provenance.OBSERVED,
            evidence = emptyList(),
        )

    private fun parse(
        trials: String,
        rejected: MutableList<String> = mutableListOf(),
        valid: String = """{"field": 1, "value": "100"}""",
    ): Map<FormModel, FormTrials> {
        val output = Json.parseToJsonElement("""{"forms": [{"form": 1, "valid": [$valid], "trials": [$trials]}]}""").jsonObject
        return FormTrialsProtocol.parse(output, page, listOf(transfer), rejected)
    }

    @Test
    fun `a trial keeps the page's own rule and what must follow, by the fields' selectors`() {
        val found =
            parse(
                """
                {"set": [{"field": 1, "value": "9"}], "work": "", "expect": "REFUSED", "shows": ["Error"], "hides": [], "changes": [], "rule": "minimum  10 AZN"},
                {"set": [{"field": 1, "value": "20"}, {"field": 2, "value": "EUR"}], "work": "20*1", "expect": "ACCEPTED", "shows": ["20.40"],
                 "hides": ["Old row", "never there"], "changes": [{"label": "Balance:", "by": "-20.4"}, {"label": "Nowhere", "by": "1"}], "rule": "Maximum 5"}
                """,
            ).getValue(transfer)

        found.valid shouldBe mapOf("#amount" to "100")
        found.trials shouldContainExactly
            listOf(
                FormTrial(TrialExpectation.REFUSED, mapOf("#amount" to "9"), rule = "minimum  10 AZN"),
                FormTrial(
                    TrialExpectation.ACCEPTED,
                    mapOf("#amount" to "20", "#cur" to "EUR"),
                    shows = listOf("20.40"),
                    hides = listOf("Old row"),
                    changes = listOf(ExpectedChange("Balance", "-20.4")),
                ),
            )
    }

    @Test
    fun `the name of a field and a lone word are no rule of the page`() {
        val named = page.copy(visibleText = page.visibleText + "\nAmount\nTransfer")
        val answer =
            listOf("Amount", "Transfer", "Minimum 10 AZN").joinToString {
                """{"set": [{"field": 1, "value": "9"}], "expect": "REFUSED", "rule": "$it"}"""
            }
        val output = Json.parseToJsonElement("""{"forms": [{"form": 1, "valid": [], "trials": [$answer]}]}""").jsonObject

        FormTrialsProtocol
            .parse(output, named, listOf(transfer), mutableListOf())
            .getValue(transfer)
            .trials
            .map { it.rule } shouldBe
            listOf(null, null, "Minimum 10 AZN")
    }

    @Test
    fun `a form that changes the tester's own account is told from one that only names somebody`() {
        fun with(
            name: String,
            type: String = "text",
        ) = transfer.copy(fields = listOf(FieldModel(name, name, type, true, null, "#x")))

        FormTrialsProtocol.changesOwnAccount(with("username"), "/user/settings") shouldBe true
        FormTrialsProtocol.changesOwnAccount(with("new", "password"), "/security") shouldBe true
        FormTrialsProtocol.changesOwnAccount(with("email", "email"), "/contact") shouldBe false
        FormTrialsProtocol.changesOwnAccount(with("title"), "/user/settings") shouldBe false
        FormTrialsProtocol.changesOwnAccount(with("password", "password").copy(kind = ActionKind.REGISTER), "/register") shouldBe false
    }

    @Test
    fun `an unknown field, an option that is not offered, braces and a trial that compares nothing are dropped`() {
        val rejected = mutableListOf<String>()

        parse(
            """
            {"set": [{"field": 7, "value": "9"}], "expect": "REFUSED"},
            {"set": [{"field": 2, "value": "USD"}], "expect": "REFUSED"},
            {"set": [{"field": 1, "value": "{x}"}], "expect": "REFUSED"},
            {"set": [{"field": 1, "value": "9"}], "expect": "MAYBE"},
            {"set": [{"field": 1, "value": "9"}], "expect": "TYPED", "shows": []}
            """,
            rejected,
        ).shouldBeEmpty()

        rejected shouldHaveSize 5
        rejected[1] shouldContain "does not offer 'USD'"
    }

    @Test
    fun `a sign-in, a deletion and a form without a button are not asked about`() {
        FormTrialsProtocol
            .asked(
                listOf(
                    transfer.copy(kind = ActionKind.LOGIN),
                    transfer.copy(kind = ActionKind.DELETE),
                    transfer.copy(submitSelector = null),
                    transfer.copy(purpose = "form 'Delete account'"),
                ),
            ).shouldBeEmpty()
        FormTrialsProtocol.asked(listOf(transfer)) shouldContainExactly listOf(transfer)
        FormTrialsProtocol.userMessage(page, null, listOf(transfer), 10, 1000) shouldContain
            "field 2: \"Currency\" (select) one of: \"AZN\" / \"EUR\""
    }
}
