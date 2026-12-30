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
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

class RecordFormTest {
    @ParameterizedTest
    @CsvSource("Voucher Name,true", "Channel name *,true", "Release title,true", "User name,false", "Host name,false", "Company name,false")
    fun `a thing of any kind is called by its own name field`(
        label: String,
        found: Boolean,
    ) {
        val first = FormField("#limit", "text", "Usage limit", optional = false, value = "1", required = true)
        val name = FormField("#name", "text", label, optional = false)

        (RecordForm.of(listOf(first, name), "/things")?.name?.selector == "#name") shouldBe found
    }

    private fun day(label: String) = FormField("#$label", "date", label, optional = false)

    private fun periodOf(
        start: String,
        end: String,
    ) = RecordForm.of(listOf(FormField("#name", "text", "Name", optional = false), day(start), day(end)), "/things")?.period

    @ParameterizedTest
    @CsvSource(
        "Event start,Registration ends",
        "Course start,Enrolment end",
        "Start date,Registration ends",
        "Başlama tarixi,Qeydiyyatın bitmə tarixi",
        "Дата начала,Окончание регистрации",
        "Etkinlik başlangıcı,Kayıt bitişi",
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
        "Course start,Course end",
        "Etkinlik başlangıcı,Etkinlik bitişi",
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
        val fields = listOf(FormField("#name", "text", "Name", optional = false))

        RecordForm.refusal(page, "#go", fields, button, listed = true) shouldBe null
    }

    @ParameterizedTest
    @CsvSource("Göndər,Mesajınız", "Отправить,Сообщение", "Gönder,İleti", "Send,Message", "Submit,Your message", "Save,Mesajınız")
    fun `a form that writes to somebody is left alone, wherever it stands`(
        button: String,
        message: String,
    ) {
        val name = FormField("#name", "text", "Adınız", optional = false)
        val fields = listOf(name, FormField("#text", "textarea", message, optional = false))
        val answered =
            listOf(name, FormField("#mail", "email", "E-mail", optional = false), FormField("#q", "textarea", "?", optional = false))

        (RecordForm.refusal("/", "#go", fields, button, listed = true) != null) shouldBe true
        (RecordForm.refusal("/things/new", "#go", answered, button) != null) shouldBe true
    }

    @ParameterizedTest
    @CsvSource(
        "Write a note about this page update (optional).,true",
        "Commit message,false",
        "Message,false",
        "Note for the team,false",
        "Message for the change manager,false",
        "Message about this update,false",
        "Send followers a note about this update,false",
        "Note about this update,false",
        "Note about this page update for your manager,false",
        "Message to customers: a note about this edit,false",
    )
    fun `a note kept with the change is no message to somebody`(
        says: String,
        kept: Boolean,
    ) {
        val note = FormField("#note", "text", says, optional = true, names = "message")
        val title = FormField("#title", "text", "Title", optional = false)
        val text = FormField("#text", "textarea", "Content", optional = false)

        (RecordForm.refusal("/things/new", "#go", listOf(title, text, note), "Save page") == null) shouldBe kept
        RecordForm.refusal("/things/new", "#go", listOf(note), "Save page") shouldBe "its form writes to somebody"
        for (beside in listOf(FormField("#n", "checkbox", "Notify followers", optional = true), title.copy(label = "Recipients"))) {
            RecordForm.refusal("/things/new", "#go", listOf(title, note, beside), "Save page") shouldBe "its form writes to somebody"
        }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Записаться", "Записаться на приём", "Make an appointment", "Make a reservation", "Save my seat", "Yer saxla", "Masa saxla",
            "Yeni randevu", "Новая запись", "Add me to the list", "Randevu oluştur", "Görüş yarat", "Create", "Save", "Add",
        ],
    )
    fun `whoever asks for a phone or an address gets no invented visitor`(button: String) {
        val name = FormField("#name", "text", "Name", optional = false)
        for (contact in listOf(FormField("#c", "tel", "", optional = false), FormField("#c", "text", "E-mail", optional = false))) {
            (RecordForm.refusal("/", "#go", listOf(name, contact), button) != null) shouldBe true
            (RecordForm.refusal("/visits/new", "#go", listOf(name, contact), button, listed = true) != null) shouldBe true
        }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Add member", "Add user", "Add administrator", "Create employee", "Üzv əlavə et", "İstifadəçi yarat",
            "Добавить участника", "Создать пользователя", "Kullanıcı ekle", "Book now", "Yer saxla", "Reserve", "Забронировать",
            "Book", "Book room", "Bron et", "Enroll", "Join", "Записаться", "Katıl", "Qoşul",
        ],
    )
    fun `a button that lets somebody in or books something makes no record`(button: String) {
        val fields = listOf(FormField("#name", "text", "Name", optional = false))

        (RecordForm.refusal("/things/new", "#go", fields, button, listed = true) != null) shouldBe true
    }

    @ParameterizedTest
    @ValueSource(strings = ["Add book", "New book", "Create", "Bronze əlavə et"])
    fun `a book in a library is a record`(button: String) {
        val fields = listOf(FormField("#name", "text", "Title", optional = false))

        RecordForm.refusal("/books/new", "#go", fields, button, listed = true) shouldBe null
    }

    @Test
    fun `who is added by a username is no record`() {
        val fields = listOf(FormField("#name", "text", "Username", optional = false))

        (RecordForm.refusal("/groups", "#go", fields, "Add", listed = true) != null) shouldBe true
    }

    @ParameterizedTest
    @CsvSource(
        "/,Göndər,true",
        "/things,Submit,true",
        "/things/new,Отправить,false",
        "/things,Yadda saxla,false",
        "/things press #add,OK,false",
    )
    fun `something has to say that a record is made`(
        page: String,
        button: String,
        refused: Boolean,
    ) {
        val fields = listOf(FormField("#name", "text", "Name", optional = false))

        (RecordForm.refusal(page, "#go", fields, button) != null) shouldBe refused
    }
}
