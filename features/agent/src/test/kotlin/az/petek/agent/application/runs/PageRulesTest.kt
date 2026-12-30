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
import org.junit.jupiter.api.Test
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
            "Название не должно повторяться",
            "Ad təkrarlanmamalıdır",
            "Name cannot be repeated",
            "The code must be short and the name must be unique",
            "Kod boş ola bilər, amma ad unikal olmalıdır",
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
            "Names can be repeated, but the code must be unique",
            "Названия могут повторяться, но код должен быть уникальным",
            "Adlar təkrarlana bilər, amma kod unikal olmalıdır",
            "İsimler tekrarlanabilir ama kod benzersiz olmalıdır",
            "Title must be short and the slug unique",
            "Every name must have a unique e-mail",
            "Username must be unique",
            "User name must be unique",
            "İstifadəçi adı unikal olmalıdır",
            "Название не должно быть уникальным",
            "The code, type and name must be unique together",
            "The combination of code and name must be unique",
            "Name must be unique within the category",
            "Title must be unique per project",
            "Name must be unique for each customer",
            "Название должно быть уникальным в пределах категории",
            "Ad kateqoriya daxilində unikal olmalıdır",
            "İsim her proje için benzersiz olmalıdır",
        ],
    )
    fun `a page that says a name may be taken twice, or only names the field, has no such rule`(line: String) {
        PageRules.unique(line) shouldBe null
    }

    @Test
    fun `a name with another word beside it is the field's only when the form calls it so`() {
        val line = "The project name must be unique"

        PageRules.unique(line, "Project name *") shouldBe line
        PageRules.unique("Название проекта должно быть уникальным", "Название проекта") shouldBe "Название проекта должно быть уникальным"
        PageRules.unique(line, "Name") shouldBe null
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Registration must end before the start of the event",
            "The end date must be before the start date",
            "The end date may be after the start date",
            "The end date does not have to be after the start date",
            "Registration end must be after the start date",
            "Qeydiyyatın bitmə tarixi başlama tarixindən əvvəl olmalıdır",
        ],
    )
    fun `a sentence about something else, or the other way round, does not put the end last`(line: String) {
        PageRules.endAfterStart(line) shouldBe null
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "The end date must be after the start date.",
            "End date can't be earlier than start date",
            "The start date must be before the end date",
            "Дата окончания не должна быть раньше даты начала",
            "Bitmə tarixi başlama tarixindən əvvəl olmamalıdır",
            "Bitiş tarihi başlangıçtan önce olmamalı",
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
