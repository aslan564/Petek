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

import az.petek.browser.domain.PageElement
import az.petek.explorer.support.Models
import az.petek.explorer.support.Models.field
import az.petek.explorer.support.Models.form
import az.petek.explorer.support.Models.page
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/**
 * The explorer reads sites in English, Azerbaijani, Russian and Turkish alike: every rule that goes by words is asked the
 * same question in all four, also in capitals, as a site's style sheet may write them.
 */
class FourLanguagesTest {
    private fun wrong(
        words: List<String>,
        fits: (String) -> Boolean,
    ): List<String> = words.flatMap { listOf(it, it.uppercase(), it.replace('i', 'İ').uppercase()) }.distinct().filterNot(fits)

    private fun kindOf(
        button: String,
        vararg types: String,
        method: String = "POST",
    ): FormClassifier.Classification {
        val fields = types.withIndex().joinToString("") { (at, type) -> """<input name="f$at" type="$type">""" }
        val document = HtmlScanner.scan("""<form method="$method">$fields<button type="submit">$button</button></form>""")
        return FormClassifier.classify(document.forms.single(), null)
    }

    @Test
    fun `a link that signs out, deletes, cancels or decides is never followed`() {
        wrong(
            listOf("Log out", "Sign out", "Delete", "Remove", "Unsubscribe", "Approve", "Reject") +
                listOf("Çıxış", "Hesabdan çıx", "Sil", "Ləğv et", "Təsdiqlə", "Rədd et", "Abunəlikdən çıx") +
                listOf(
                    "Выйти",
                    "Выход",
                    "Удалить",
                    "Удаление",
                    "Отменить заказ",
                    "Отписаться",
                    "Одобрить",
                    "Отклонить",
                    "Завершить сеанс",
                ) +
                listOf("Çıkış", "Çıkış yap", "Oturumu kapat", "Sil", "Kaldır", "Siparişi iptal et", "Abonelikten çık", "Onayla", "Reddet"),
        ) { LinkPolicy.looksUnsafe(it) }.shouldBeEmpty()
    }

    @Test
    fun `an ordinary page is followed although its name is close to a dangerous word`() {
        listOf(
            "Silver plans",
            "Təsdiqlər",
            "Silsilə",
            "Выходные дни",
            "Удалённая работа",
            "Одежда",
            "Отзывы",
            "Çıkarma işlemleri",
            "Onay bekleyenler",
            "İptal ve iade koşulları",
            "Silgi",
            "Kaldıraç",
        ).filter { LinkPolicy.looksUnsafe(it) }.shouldBeEmpty()
    }

    @Test
    fun `a button after which something is gone for good is known`() {
        wrong(
            listOf("Delete", "Close my account", "Clear all", "Factory reset") +
                listOf("Sil", "Hesabı bağla", "Hesabımı bağla", "Hamısını təmizlə", "Bazanı sıfırla") +
                listOf(
                    "Удалить",
                    "Удаление аккаунта",
                    "Закрыть аккаунт",
                    "Закрыть счёт",
                    "Удалить учётную запись",
                    "Очистить всё",
                    "Очистить базу",
                ) +
                listOf(
                    "Sil",
                    "Kaldır",
                    "Hesabı kapat",
                    "Hesabımı kapat",
                    "Tümünü temizle",
                    "Veritabanını sıfırla",
                    "Fabrika ayarlarına dön",
                ),
        ) { LinkPolicy.looksIrreversible(it) }.shouldBeEmpty()
    }

    @Test
    fun `a lone button says what it does`() {
        val kinds =
            mapOf(
                ActionKind.OTHER to listOf("Logout", "Çıxış", "Выйти", "Выход", "Çıkış yap"),
                ActionKind.DELETE to listOf("Delete", "Sil", "Удалить", "Kaldır"),
                ActionKind.APPROVE to listOf("Approve", "Təsdiqlə", "Одобрить", "Утвердить", "Onayla", "Kabul et"),
                ActionKind.REJECT to listOf("Reject", "Rədd et", "İmtina et", "Отклонить", "Отказать", "Reddet"),
                ActionKind.ASSIGN to listOf("Assign", "Təyin et", "Назначить", "Görevlendir"),
                ActionKind.CREATE to
                    listOf("Create", "Yarat", "Əlavə et", "Göndər", "Создать", "Добавить", "Отправить", "Oluştur", "Ekle", "Gönder"),
                ActionKind.UPDATE to
                    listOf(
                        "Save",
                        "Edit",
                        "Yadda saxla",
                        "Dəyiş",
                        "Düzəliş et",
                        "Сохранить",
                        "Изменить",
                        "Обновить",
                        "Kaydet",
                        "Düzenle",
                        "Güncelle",
                    ),
            )
        for ((kind, words) in kinds) withClue(kind) { wrong(words) { FormClassifier.buttonKind(it) == kind }.shouldBeEmpty() }
    }

    @Test
    fun `a sign-in, a sign-up and a search are told by their button`() {
        wrong(listOf("Sign up", "Register", "Qeydiyyatdan keç", "Зарегистрироваться", "Регистрация", "Kaydol", "Kayıt ol", "Üye ol")) {
            kindOf(it, "email", "password").kind == ActionKind.REGISTER && kindOf(it, "email").kind == ActionKind.REGISTER
        }.shouldBeEmpty()
        wrong(listOf("Log in", "Sign in", "Daxil ol", "Войти", "Giriş yap", "Oturum aç")) {
            kindOf(it, "email", "password").kind == ActionKind.LOGIN && kindOf(it, "email").kind == ActionKind.LOGIN
        }.shouldBeEmpty()
        wrong(listOf("Search", "Axtar", "Найти", "Поиск", "Искать", "Ara", "Filtrele")) {
            kindOf(it, "text", method = "GET").purpose.startsWith("search form")
        }.shouldBeEmpty()
    }

    @Test
    fun `a webhook's secret beside a save button is a field like any other`() {
        wrong(listOf("Add", "Save", "Əlavə et", "Yadda saxla", "Saxla", "Добавить", "Сохранить", "Ekle", "Kaydet")) {
            kindOf(it, "url", "text", "password").kind !in setOf(ActionKind.REGISTER, ActionKind.LOGIN)
        }.shouldBeEmpty()
        wrong(listOf("Save profile", "Profili saxla", "Сохранить профиль", "Добавить пользователя", "Profili kaydet", "Kullanıcı ekle")) {
            kindOf(it, "url", "text", "password").kind == ActionKind.REGISTER
        }.shouldBeEmpty()
    }

    @Test
    fun `a button that cancels, closes or changes the language sends no fields`() {
        fun sends(button: String) =
            HtmlScanner.scan("""<html><body><div><input name="a"><button>$button</button></div></body></html>""").let {
                LooseForms.of(it.looseFields, it.looseButtons).isNotEmpty()
            }
        wrong(
            listOf("Cancel", "Back", "Clear", "English") +
                listOf("Ləğv et", "Geri", "Bağla", "Təmizlə", "Sıfırla", "Azərbaycanca", "Azərbaycan dili") +
                listOf("Отмена", "Отменить", "Назад", "Закрыть", "Очистить", "Сбросить", "Выход", "Русский") +
                listOf("İptal", "Vazgeç", "Geri", "Kapat", "Temizle", "Sıfırla", "Göster", "Gizle", "Çıkış", "Türkçe"),
        ) { !sends(it) }.shouldBeEmpty()
        wrong(listOf("Send", "Göndər", "Отправить", "Gönder", "Geri bildirim gönder")) { sends(it) }.shouldBeEmpty()
    }

    @Test
    fun `a text kept before the run, the account and the settings are left alone`() {
        val kept = field("title").copy(prefilled = true)

        fun left(
            purpose: String,
            field: FieldModel,
            kind: ActionKind = ActionKind.SUBMIT,
        ) = NotOurs.reason(form(kind, "go", null, field).copy(purpose = "form '$purpose'"), "/x") != null
        wrong(
            listOf("Edit", "Redaktə et", "Düzəliş et", "Редактировать", "Изменить", "Düzenle", "Değiştir"),
        ) { left(it, kept) }.shouldBeEmpty()
        wrong(listOf("My account", "Hesabım", "Profil", "Мой профиль", "Настройки аккаунта", "Hesabım", "Ayarlar")) {
            left(it, field("mail", "email"))
        }.shouldBeEmpty()
        wrong(listOf("New", "Yeni", "Новая запись", "Создать", "Oluştur", "Ekle")) { !left(it, kept, ActionKind.UPDATE) }.shouldBeEmpty()
    }

    @Test
    fun `a shop and a news site are known`() {
        fun kind(vararg titles: String) = SiteKinds.of(Models.model(titles.map { page("/$it", title = it) }, emptyList())).kind
        val shops =
            listOf(
                "Product" to "Cart",
                "Məhsullar" to "Səbət",
                "SİFARİŞLƏR" to "MƏHSULLAR",
                "Товары" to "Корзина",
                "Ürünler" to "Sepetim",
            )
        shops.filter { (a, b) -> kind(a, b) != SiteKind.SHOP }.shouldBeEmpty()
        val news = listOf("News" to "Article", "Xəbərlər" to "Məqalə", "Новости" to "Статьи", "Haberler" to "Makaleler")
        news.filter { (a, b) -> kind(a, b) != SiteKind.NEWS }.shouldBeEmpty()
    }

    @Test
    fun `the fields of a sign-up are told by their labels`() {
        val forms =
            listOf(
                listOf("Full name", "E-mail", "Phone"),
                listOf("Ad soyad", "E-poçt", "Telefon"),
                listOf("Имя", "Эл. почта", "Телефон"),
                listOf("İsim", "E-posta", "Cep telefonu"),
            )
        for (labels in forms) {
            for (written in listOf(labels, labels.map { it.uppercase() })) {
                val fields = written.mapIndexed { at, label -> field("f$at", required = true).copy(label = label) }
                val site =
                    Models.model(
                        listOf(page("/join", form(ActionKind.REGISTER, "go", "/join", *fields.toTypedArray()))),
                        emptyList(),
                    )
                val gate = GateMaps.of(site).register!!
                withClue(written) {
                    gate.unmapped.shouldBeEmpty()
                    gate.selectors.keys
                        .filter { it != "register.submit" }
                        .toSet() shouldBe
                        setOf("register.name", "register.email", "register.phone")
                }
            }
        }
    }

    @Test
    fun `a user name to sign in with, a forgotten password and an invitation are found`() {
        wrong(listOf("Username", "İstifadəçi adı", "Логин", "Имя пользователя", "Kullanıcı adı")) {
            val login = form(ActionKind.LOGIN, "go", "/in", field("a").copy(label = it), field("b", "password"))
            "login.email" in GateMaps.of(Models.model(listOf(page("/in", login)), emptyList())).login!!.selectors
        }.shouldBeEmpty()
        wrong(
            listOf(
                "Forgot password",
                "Şifrəni unutmusunuz?",
                "Parolun bərpası",
                "Забыли пароль?",
                "Восстановление пароля",
                "Şifremi unuttum",
            ),
        ) {
            GateMaps.of(Models.model(listOf(page("/x", title = it)), emptyList())).forgotPassword
        }.shouldBeEmpty()
        wrong(listOf("Invitation", "Dəvət kodu", "Şirkət kodu", "Приглашение", "Код компании", "Davet kodu", "Şirket kodu")) {
            val join = form(ActionKind.SUBMIT, "go", "/x", field("a").copy(label = it))
            GateMaps.joinPages(Models.model(listOf(page("/x", join)), emptyList())).isNotEmpty()
        }.shouldBeEmpty()
    }

    @Test
    fun `departments are read without the line that asks to choose one`() {
        for ((label, choose) in listOf(
            "Department" to "Select…",
            "Şöbə" to "Seçin",
            "Отдел" to "Выберите отдел",
            "Departman" to "Seçiniz",
            "Bölüm" to "Tümü",
        )) {
            for (written in listOf(label, label.uppercase())) {
                val list = field("d", "select").copy(label = written, options = listOf(choose, choose.uppercase(), "IT"))
                withClue(written) {
                    Departments.seen(Models.model(listOf(page("/x", form(ActionKind.CREATE, "go", null, list))), emptyList())) shouldBe
                        listOf("IT")
                }
            }
        }
    }

    @Test
    fun `a refusal and the button that deletes a trial's own record are known`() {
        wrong(
            listOf(
                "Invalid value",
                "Düzgün deyil",
                "Səhv format",
                "Ошибка",
                "Неверный формат",
                "Обязательное поле",
                "Hatalı değer",
                "Geçersiz",
                "Zorunlu alan",
            ),
        ) { TrialWords.refuses(it) }.shouldBeEmpty()
        wrong(listOf("Delete", "Sil", "Удалить", "Sil", "Kaldır")) { TrialWords.DELETE.matches(it) }.shouldBeEmpty()
    }

    @Test
    fun `what a secret field holds never reaches the model`() {
        wrong(listOf("Password", "Parol", "Şifrə", "Kod", "Kart nömrəsi", "Пароль", "Код", "Номер карты", "Şifre", "Parola")) {
            PromptRedaction.isSecretField(
                PageElement(ref = 1, role = "textbox", name = it, tag = "input", testId = null, value = "x", enabled = true),
            )
        }.shouldBeEmpty()
    }

    @Test
    fun `a longer word that only begins like a verb of a button does not mean that verb`() {
        listOf("Bağlantılar", "Katılımcılar", "Kaldıraç", "Başlanğıc", "Yayınlar", "Bağlantı")
            .filter { FormClassifier.buttonKind(it) != null }
            .shouldBeEmpty()
        kindOf("Katılımcı ekle", "text", "text").kind shouldBe ActionKind.CREATE
        kindOf("Kaldıraç hesapla", "text", "text").kind shouldBe ActionKind.SUBMIT
        Keywords.containsStem("Bağlantı", listOf("bağla!")) shouldBe false
        Keywords.containsStem("BAĞLA", listOf("bağla!")) shouldBe true
    }

    @Test
    fun `a job, a debt and a department are not refusals`() {
        listOf("Должность", "Должники", "Задолженность")
            .filter { TrialWords.refuses(it) }
            .shouldBeEmpty()
        wrong(listOf("Имя должно быть длиннее", "Пароль должен быть длиннее")) {
            TrialWords.refuses(it)
        }.shouldBeEmpty()
    }

    @Test
    fun `an integration page is known by its address in every language`() {
        listOf("integrations", "inteqrasiya", "inteqrasiyalar", "интеграция", "интеграции", "entegrasyon", "entegrasyonlar")
            .filter { NotOurs.reason(form(ActionKind.CREATE, "go", null, field("name", "text")), "/panel/$it") == null }
            .shouldBeEmpty()
    }

    @Test
    fun `an e-mail address of the account in use is known by its label`() {
        fun left(label: String) =
            NotOurs.reason(form(ActionKind.UPDATE, "go", null, field("f1", "text").copy(label = label)), "/profile") != null
        wrong(listOf("E-mail", "E-poçt", "E-poçt ünvanı", "Эл. почта", "E-posta", "E-posta adresi", "Kullanıcı adı")) { left(it) }
            .shouldBeEmpty()
        listOf("Posta kodu", "Poçt indeksi", "Doğum yeri").filter { left(it) }.shouldBeEmpty()
    }

    @Test
    fun `a password field in the genitive is masked too`() {
        listOf("Подтверждение пароля", "Повторите пароль", "Parolu təkrar edin", "Şifrenizi girin")
            .filterNot {
                PromptRedaction.isSecretField(
                    PageElement(ref = 1, role = "textbox", name = it, tag = "input", testId = null, value = "x", enabled = true),
                )
            }.shouldBeEmpty()
    }

    @Test
    fun `a list of measures or finishes is no list of departments`() {
        fun seen(label: String) =
            Departments.seen(
                Models.model(
                    listOf(
                        page("/x", form(ActionKind.CREATE, "go", null, field("d", "select").copy(label = label, options = listOf("kg")))),
                    ),
                    emptyList(),
                ),
            )
        listOf("Birim", "Ölçü birimi", "Birim fiyat", "Отделка", "Отдельно").filter { seen(it).isNotEmpty() }.shouldBeEmpty()
        listOf("Отдел", "ОТДЕЛ", "Отделы", "Название отдела", "Departman").filter { seen(it).isEmpty() }.shouldBeEmpty()
    }

    @Test
    fun `a button that confirms a code sends it, and one beside a comment does not`() {
        fun form(
            field: String,
            button: String,
        ) = HtmlScanner.scan("""<html><body><div><input $field><button>$button</button></div></body></html>""").let {
            LooseForms.of(it.looseFields, it.looseButtons).singleOrNull()
        }
        val confirm = listOf("Verify", "Confirm", "Təsdiqlə", "Kodu təsdiqlə", "Подтвердить", "Onayla", "Doğrula")
        for (code in listOf("""name="code"""", """name="x" autocomplete="one-time-code"""")) {
            wrong(confirm) { button ->
                form(code, button)?.let { FormClassifier.classify(it, null).purpose.startsWith("verification form") } == true
            }.shouldBeEmpty()
        }
        wrong(listOf("Approve", "Təsdiqlə", "Подтвердить", "Onayla")) { form("""name="comment"""", it) == null }.shouldBeEmpty()
        wrong(listOf("Reject", "Rədd et", "Отклонить", "Reddet")) { form("""name="code"""", it) == null }.shouldBeEmpty()
    }

    @Test
    fun `the end of an account is known in every form of its words`() {
        wrong(
            listOf(
                "Close your account",
                "Close all my accounts",
                "Cancel account",
                "Deactivate account",
                "Hesablarımı bağla",
                "Hesabı dayandır",
                "Hesabı bağlamaq",
                "Hesabı tamamilə bağla",
                "Hesabın bağlanması",
            ) +
                listOf("Hesabı bağlayın", "Hesabı deaktiv et", "Hesabın silinməsi", "Üzvlüyü ləğv et") +
                listOf("Закрыть мой аккаунт", "Закройте счёт", "Деактивировать аккаунт", "Убрать") +
                listOf("Hesap silme", "Hesabı kapatmak", "Hesabımı kalıcı olarak kapat", "Hesabı kaldırmak", "Kaldırın") +
                listOf(
                    "Hesabı devre dışı bırak",
                    "Hesabı dondur",
                    "Üyeliği sonlandır",
                    "Üyeliği iptal et",
                    "Üyelikten ayrıl",
                    "Kaydı kaldırma",
                ),
        ) { LinkPolicy.looksIrreversible(it) && LinkPolicy.looksUnsafe(it) }.shouldBeEmpty()
        listOf("Hesab bağlantıları", "Hesabat", "Kaldıraç", "Silindir", "Закрытые счета", "Счётчики", "Kredi hesaplama", "Close")
            .filter { LinkPolicy.looksIrreversible(it) || LinkPolicy.looksUnsafe(it) }
            .shouldBeEmpty()
    }

    @Test
    fun `a link that cancels an order or accepts something is never followed`() {
        wrong(
            listOf(
                "Cancel order",
                "Cancel subscription",
                "End session",
                "Cancel plan",
                "Cancel appointment",
                "End subscription",
                "Randevuyu iptal et",
                "Bileti ləğv et",
                "Отменить запись",
                "Aboneliği durdur",
                "Отказаться от подписки",
                "Accept",
                "Təsdiq et",
                "Sifarişin ləğvi",
                "Çıxmaq",
            ) +
                listOf("Отмена заказа", "Отмена подписки", "Аннулировать заказ", "Принять", "Завершить сеанс") +
                listOf("İptal", "Aboneliği iptal edin", "Oturumu kapatın", "Kabul et"),
        ) { LinkPolicy.looksUnsafe(it) }.shouldBeEmpty()
        listOf("/siparis/5/iptal", "/account/udalit", "/vyhod", "/orders/5/cancel").filterNot { LinkPolicy.looksUnsafe(it) }.shouldBeEmpty()
        listOf(
            "İptal ve iade koşulları",
            "Sipariş iptal ve iade koşulları",
            "Cancellation policy",
            "End users",
            "Stop words",
            "Cancelled",
            "İptal edilenler",
            "Условия отмены",
            "Sifarişlər",
            "Kabul edilenler",
        ).filter { LinkPolicy.looksUnsafe(it) }
            .shouldBeEmpty()
    }

    @Test
    fun `a button that ends something sends no loose form, one that confirms the user's own does`() {
        fun sends(
            button: String,
            vararg names: String,
        ) = HtmlScanner
            .scan("<html><body><div>${names.joinToString("") { "<input name=$it>" }}<button>$button</button></div></body></html>")
            .let { LooseForms.of(it.looseFields, it.looseButtons).isNotEmpty() }
        wrong(listOf("Hesabı bağlamaq", "Hesabı bağlayın", "Hesabın bağlanması", "Hesabı kaldırmak", "Kaldırın", "Hesap silme")) {
            !sends(it, "reason")
        }.shouldBeEmpty()
        wrong(listOf("Confirm order", "Sifarişi təsdiqlə", "Подтвердить заказ", "Siparişi onayla", "Sepeti onayla")) {
            sends(it, "address", "city") && sends(it, "address", "note")
        }.shouldBeEmpty()
        wrong(listOf("Sifarişi təsdiqlə", "Подтвердить заказ", "Siparişi onayla")) { !sends(it, "q") && !sends(it, "q", "status") }
            .shouldBeEmpty()
        wrong(listOf("Təsdiqlə", "Подтвердить", "Onayla")) { sends(it, "address", "city") && !sends(it, "reason", "city") }.shouldBeEmpty()
        wrong(listOf("Təsdiqlə", "Подтвердить", "Onayla", "Sifarişi təsdiqlə və ödə", "Подтвердить заказ и оплатить")) {
            !sends(it, "from", "to") && !sends(it, "card", "expiry", "cvc") && !sends(it, "iban", "amount")
        }.shouldBeEmpty()
        wrong(listOf("Sorğunu təsdiqlə", "Подтвердить заявку", "Talebi onayla", "Accept offer", "Ödənişi təsdiqlə", "Подтвердить оплату")) {
            !sends(it, "comment", "amount", "code") && !sends(it, "code")
        }.shouldBeEmpty()
        wrong(listOf("Geri arama iste", "Geri ödeme talep et", "Bağlantı ekle", "Reset password", "Şifremi sıfırla")) { sends(it, "a") }
            .shouldBeEmpty()
        wrong(listOf("Geri", "Geri dön", "Назад", "Sıfırla", "Сбросить")) { !sends(it, "a") }.shouldBeEmpty()
    }

    @Test
    fun `an address in letters of its own language is read as it is written`() {
        val encoded = "/%D0%B8%D0%BD%D1%82%D0%B5%D0%B3%D1%80%D0%B0%D1%86%D0%B8%D0%B8"
        Keywords.readable(encoded) shouldBe "/интеграции"
        listOf("100% cotton", "50%25", "a%20b", "%D0", "%zz").forEach { Keywords.readable(it) shouldBe it }
        (NotOurs.reason(form(ActionKind.CREATE, "go", null, field("name", "text")), encoded) != null) shouldBe true
        val settings = "/t%C9%99nziml%C9%99m%C9%99l%C9%99r"
        (NotOurs.reason(form(ActionKind.UPDATE, "go", null, field("mail", "email")), settings) != null) shouldBe true
        listOf("/dogrulama", "/t%C9%99sdiq", "/%D0%BF%D0%BE%D0%B4%D1%82%D0%B2%D0%B5%D1%80%D0%B6%D0%B4%D0%B5%D0%BD%D0%B8%D0%B5")
            .filterNot { GateMaps.isGatePage(page(it)) }
            .shouldBeEmpty()
    }

    @Test
    fun `a calculator, a set-up shop and a partner page are not what their words hold`() {
        listOf("/kredi-hesaplama", "/hesapla", "/профилактика")
            .filter { NotOurs.reason(form(ActionKind.SUBMIT, "go", null, field("mail", "email")), it) != null }
            .shouldBeEmpty()

        fun kind(vararg titles: String) = SiteKinds.of(Models.model(titles.map { page("/$it", title = it) }, emptyList())).kind
        (kind("Onlayn mağazanızı qurun", "Haqqımızda") == SiteKind.SHOP) shouldBe false
        (kind("Стать партнёром", "Блог") == SiteKind.NEWS) shouldBe false
        (kind("Üye olmak istiyorum", "Haberler") == SiteKind.NEWS) shouldBe false
    }

    @Test
    fun `a message that a trial was not taken is told from one that thanks`() {
        wrong(
            listOf(
                "Не удалось сохранить",
                "Заполните поле",
                "Введите имя",
                "Lütfen adı doldurun",
                "Kayıt oluşturulamadı",
                "Kaydedilemedi",
            ) +
                listOf(
                    "Müraciət göndərilmədi",
                    "Bu sahə tələb olunur",
                    "Обязательно для заполнения",
                    "Имя обязательно",
                    "Göndərilə bilmədi",
                    "Your record was not saved",
                ),
        ) { TrialWords.refuses(it) }.shouldBeEmpty()
        listOf(
            "Спасибо! Мы обязательно свяжемся с вами",
            "Tələbiniz qəbul olundu",
            "Tələbə əlavə edildi",
            "Kaydedildi",
            "Göndərildi",
            "Hələ mesaj göndərilmədi",
        ).filter(TrialWords::refuses)
            .shouldBeEmpty()
    }
}
