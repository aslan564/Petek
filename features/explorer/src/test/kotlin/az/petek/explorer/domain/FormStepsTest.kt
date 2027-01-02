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

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

class FormStepsTest {
    private fun field(
        label: String,
        type: String = "text",
        example: String = "",
    ) = FieldModel(label, name = "", type = type, required = false, testId = null, selector = label, example = example)

    private fun values(vararg fields: FieldModel) =
        FormSteps
            .values(
                FormModel("stay", ActionKind.entries.first(), fields.toList(), "#next", "GET", null, Provenance.OBSERVED, emptyList()),
                LocalDate.of(2031, 1, 30),
            ).values
            .toList()

    @Test
    fun `every next day of a form is a later one`() {
        values(field("From", "date"), field("Date of birth", "date"), field("To", "date"), field("Back", example = "31.12.2026")) shouldBe
            listOf("2031-01-31", "1990-01-15", "2031-02-01", "02.02.2031")
    }

    @Test
    fun `an example says what a field without telling words takes`() {
        values(
            field("Reach us", example = "050 123 45 67"),
            field("Alert at", example = "95"),
            field("PIN", example = "4321"),
            field("From account", example = "1001-2002"),
            field("Name", example = "Jane"),
        ) shouldBe listOf("+15550001234", "1", "1234", "1234-5678", "Petek")
    }
}
