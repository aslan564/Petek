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

import az.petek.browser.domain.FormField
import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

class RefusalWordsTest {
    private val fields =
        listOf(
            FormField("#branch", "text", "Default Branch", optional = false, names = "default_branch branch"),
            FormField("#name", "text", "Name", optional = false, names = "name"),
        )

    private fun problem(line: String): String? =
        RefusalWords.problem(FormResult(emptyList(), false, "/", "/", setOf(FormLine(line, false)), false, false, false), fields)

    @Test
    fun `a refusal that names a field as the code does is told`() {
        problem("form.DefaultBranch must be a well-formed reference name.").shouldNotBeNull() shouldContain
            "calls the field 'Default Branch' by its name in the code, 'DefaultBranch'"
        problem("default_branch is required").shouldNotBeNull()
    }

    @Test
    fun `an error of a database, a parser or a runtime shown as the reason is told`() {
        for (line in listOf(
            "Network error SyntaxError: Unexpected token 'N', \"Not found.\" is not valid JSON",
            "ERROR: duplicate key value violates unique constraint \"groups_name_key\"",
            "java.lang.NullPointerException: Cannot invoke \"String.length()\"",
            "SQLSTATE[HY000]: general error",
        )) {
            problem(line).shouldNotBeNull() shouldContain "an error of the program"
        }
    }

    @Test
    fun `a reason in plain words is not`() {
        for (line in listOf(
            "Name is required",
            "Default Branch must be a well-formed reference name",
            "Please select a value from the list",
            "An exception to this rule must be approved",
            "Invalid name: JavaScript is not allowed",
        )) {
            problem(line).shouldBeNull()
        }
    }

    @Test
    fun `a name that is taken is a refusal, whatever else the answer looks like`() {
        for (line in listOf("A release with this tag name already exists.", "Bu ad artıq mövcuddur", "Имя уже занято", "Bu ad zaten var")) {
            withClue(line) { FormLine(line, false).refuses shouldBe true }
        }
        FormLine("You already have 3 releases", false).refuses shouldBe false
    }
}
