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

import io.kotest.matchers.shouldBe
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class PageRulesTest {
    @ParameterizedTest
    @ValueSource(
        strings = [
            "A name must be unique.",
            "Adlar unikal olmalıdır",
            "Ad təkrarlana bilməz",
            "Название должно быть уникальным",
            "İsim benzersiz olmalıdır",
        ],
    )
    fun `a page says that a name is taken once`(line: String) {
        PageRules.unique("New thing\n$line\nSave") shouldBe line
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Names do not have to be unique.",
            "Names don't need to be unique",
            "Unique name",
            "Adlar təkrarlana bilər",
            "Adın unikal olması məcburi deyil",
            "Название не обязательно должно быть уникальным",
            "Названия могут повторяться",
            "İsim benzersiz olmak zorunda değil",
        ],
    )
    fun `a page that says a name may be taken twice, or only names the field, has no such rule`(line: String) {
        PageRules.unique(line) shouldBe null
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "The end date must be after the start date.",
            "Bitmə tarixi başlama tarixindən sonra olmalıdır",
            "Дата окончания должна быть позже даты начала",
            "Bitiş tarihi başlangıçtan önce olamaz",
        ],
    )
    fun `a page says that the end comes last`(line: String) {
        PageRules.endAfterStart(line) shouldBe line
        PageRules.endAfterStart("Start date\nEnd date\nRegistration ends after 10 days") shouldBe null
    }
}
