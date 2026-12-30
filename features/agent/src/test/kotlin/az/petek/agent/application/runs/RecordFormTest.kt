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

    private fun day(label: String) = FormField("#$label", "date", label, optional = false)

    private fun periodOf(
        start: String,
        end: String,
    ) = RecordForm.of(listOf(FormField("#name", "text", "Name", optional = false), day(start), day(end)))?.period

    @ParameterizedTest
    @CsvSource(
        "Start date,Registration deadline",
        "Start date,Due date",
        "Начало курса,Срок подачи заявок",
        "Başlama tarixi,Qeydiyyat üçün son tarix",
        "Başlangıç tarihi,Son tarih",
    )
    fun `a deadline for something else is not the end of what the start begins`(
        start: String,
        end: String,
    ) {
        periodOf(start, end) shouldBe null
    }

    @ParameterizedTest
    @CsvSource(
        "Start date,End date",
        "Valid from,Valid until",
        "From,Until",
        "Registration starts,Registration deadline",
        "Начало подачи заявок,Срок подачи заявок",
        "Дата начала,Дата окончания",
        "Başlama tarixi,Bitmə tarixi",
        "Qeydiyyatın başlanması,Qeydiyyat üçün son tarix",
    )
    fun `the end of a period is told by its own words, or by what both dates are about`(
        start: String,
        end: String,
    ) {
        (periodOf(start, end) != null) shouldBe true
    }

    @ParameterizedTest
    @CsvSource(
        "/transfer,Go",
        "/contact-us,Go",
        "/team,Send invitation",
        "/wallet,Send money",
        "/bills,Pay",
        "/bal,Pul köçür",
        "/bal,Pul göndər",
        "/счет,Отправить деньги",
        "/hesap,Para gönder",
        "/команда,Пригласить",
        "/ekip,Davet et",
        "/people,Contact us",
    )
    fun `a button that does more than save, by its page or its own words, is left alone`(
        page: String,
        button: String,
    ) {
        (RecordForm.refusal(page, "#go", listOf(FormField("#name", "text", "Name", optional = false)), button) != null) shouldBe true
    }

    @ParameterizedTest
    @CsvSource(
        "/user-stories/new,Save",
        "/account-types,Create",
        "/contacts/new,Add contact",
        "/ödevler,Ödev ekle",
        "/payroll-groups,Əlavə et",
        "/tickets,Göndər",
        "/заявки,Отправить",
    )
    fun `a record that only sounds like it is not`(
        page: String,
        button: String,
    ) {
        RecordForm.refusal(page, "#go", listOf(FormField("#name", "text", "Name", optional = false)), button) shouldBe null
    }
}
