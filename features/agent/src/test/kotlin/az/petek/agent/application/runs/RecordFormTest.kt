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
import io.kotest.matchers.shouldBe
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class RecordFormTest {
    @ParameterizedTest
    @CsvSource("Voucher Name,true", "Channel name *,true", "Release title,true", "User name,false", "Host name,false", "Company name,false")
    fun `a thing of any kind is called by its own name field`(
        label: String,
        found: Boolean,
    ) {
        val first = FormField("#limit", "text", "Usage limit", optional = false, value = "1", required = true)
        val name = FormField("#name", "text", label, optional = false)

        (RecordForm.of(listOf(first, name))?.name?.selector == "#name") shouldBe found
    }
}
