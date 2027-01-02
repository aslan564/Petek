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

import az.petek.agent.domain.PageErrors
import az.petek.agent.domain.PlusAddressRefusal
import az.petek.browser.domain.FormField
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * What a site answers is read in English, Azerbaijani, Russian and Turkish alike, also in capitals: the same thing said in
 * each of the four is understood the same way.
 */
class SiteWordsTest {
    /** The [texts] that [fits] does not take, as they are and in capitals, dotted ones included. */
    private fun wrong(
        texts: List<String>,
        fits: (String) -> Boolean,
    ): List<String> = texts.flatMap { listOf(it, it.uppercase(), it.replace('i', 'İ').uppercase()) }.distinct().filterNot(fits)

    @Test
    fun `a site that did what it was asked is understood`() {
        wrong(
            listOf("Saved", "Your message was sent", "Thank you!") +
                listOf(
                    "Yadda saxlandı",
                    "Dəyişikliklər saxlanıldı",
                    "Müraciət göndərildi",
                    "Uğurla əlavə edildi",
                    "Yeniləndi",
                    "Təşəkkür edirik",
                ) +
                listOf(
                    "Успешно",
                    "Изменения сохранены",
                    "Запись сохранена",
                    "Заявка принята",
                    "Сообщение отправлено",
                    "Заказ оформлен",
                    "Готово",
                    "Добавлено",
                ) +
                listOf(
                    "Başarıyla kaydedildi",
                    "Mesajınız gönderildi",
                    "Kayıt oluşturuldu",
                    "Eklendi",
                    "Güncellendi",
                    "Tamamlandı",
                    "Siparişiniz alındı",
                    "Teşekkürler",
                ),
        ) { SiteWords.DONE.containsMatchIn(it) }.shouldBeEmpty()
    }

    @Test
    fun `a failure is not taken for a success because it holds its word`() {
        wrong(
            listOf(
                "Unsuccessful",
                "Uğursuz əməliyyat",
                "Əməliyyat uğursuz oldu",
                "Неуспешно",
                "Операция безуспешна",
                "Başarısız",
                "İşlem başarısız oldu",
            ) +
                listOf("Не сохранено", "Сообщение не отправлено"),
        ) { !SiteWords.DONE.containsMatchIn(it) && SiteWords.REFUSAL.containsMatchIn(it) }.shouldBeEmpty()
    }

    @Test
    fun `a form that was turned down is understood`() {
        wrong(
            listOf("This field is required", "Invalid value", "Please enter a name") +
                listOf(
                    "Bu sahə məcburidir",
                    "Bu xana tələb olunur",
                    "Düzgün deyil",
                    "Ad daxil edin",
                    "Etibarsız dəyər",
                    "Zəhmət olmasa seçin",
                    "Ən azı 3 simvol olmalıdır",
                ) +
                listOf(
                    "Обязательное поле",
                    "Имя обязательно",
                    "Email обязателен",
                    "Поле должно быть заполнено",
                    "Недопустимое значение",
                    "Требуется имя",
                    "Пожалуйста, выберите город",
                    "Не удалось сохранить",
                ) +
                listOf("Не менее 3 символов", "Введите имя", "Слишком короткое имя") +
                listOf(
                    "Bu alan zorunludur",
                    "Geçersiz değer",
                    "Ad gerekli",
                    "Lütfen doldurun",
                    "Boş bırakılamaz",
                    "Hatalı giriş",
                    "Adınızı girin",
                    "En az 3 karakter olmalıdır",
                ),
        ) { SiteWords.REFUSAL.containsMatchIn(it) }.shouldBeEmpty()
    }

    @Test
    fun `good news is not taken for a refusal`() {
        wrong(
            listOf("Saved", "Yadda saxlandı", "Müraciətiniz qəbul edildi", "Изменения сохранены", "Спасибо за заказ", "Заявка принята") +
                listOf("Başarıyla kaydedildi", "Siparişiniz alındı", "Teşekkürler"),
        ) { !SiteWords.REFUSAL.containsMatchIn(it) }.shouldBeEmpty()
    }

    @Test
    fun `a sign-in that was turned down is understood`() {
        wrong(
            listOf("Wrong password", "User not found") +
                listOf("Parol yanlışdır", "İstifadəçi tapılmadı", "Hesab bloklanıb", "E-poçt və ya şifrə səhvdir") +
                listOf(
                    "Неверный пароль",
                    "Пользователь не найден",
                    "Учётная запись заблокирована",
                    "Неправильный логин или пароль",
                    "Попробуйте ещё раз",
                ) +
                listOf(
                    "Şifre hatalı",
                    "Kullanıcı bulunamadı",
                    "Hesabınız kilitlendi",
                    "E-posta veya şifre yanlış",
                    "Bilgiler eşleşmiyor",
                    "Tekrar deneyin",
                ),
        ) { SiteWords.SIGN_IN_REFUSAL.containsMatchIn(it) }.shouldBeEmpty()
    }

    @Test
    fun `a page for somebody signed in offers to sign out`() {
        wrong(listOf("Log out", "Sign out", "Çıxış", "Hesabdan çıx", "Выйти", "Выход", "Çıkış", "Çıkış yap", "Oturumu kapat")) {
            SiteWords.SIGN_OUT.containsMatchIn(it)
        }.shouldBeEmpty()
        listOf("Выходные дни", "Çıxışlar", "Çıkarma").filter(SiteWords.SIGN_OUT::containsMatchIn).shouldBeEmpty()
    }

    @Test
    fun `what waits for an answer is told`() {
        wrong(
            listOf("Pending", "Təsdiq gözləyir", "Ожидает подтверждения", "На рассмотрении", "Onay bekliyor", "Beklemede", "Gözləmədədir"),
        ) {
            SiteWords.PENDING.containsMatchIn(it)
        }.shouldBeEmpty()
    }

    @Test
    fun `the next part of a list and an address field are known`() {
        wrong(
            listOf(
                "Next",
                "Next page",
                "Növbəti",
                "Sonrakı səhifə",
                "Следующая",
                "Следующая страница",
                "Далее",
                "Вперёд",
                "Sonraki",
                "Sonraki sayfa",
                "İleri",
            ),
        ) {
            SiteWords.NEXT.matches(it)
        }.shouldBeEmpty()
        wrong(
            listOf(
                "E-mail",
                "Your e-mail address",
                "E-poçt",
                "E-poçt ünvanı",
                "E-poçt ünvanınız",
                "Электронная почта",
                "Эл. почта",
                "Адрес электронной почты",
            ) +
                listOf("E-posta", "E-posta adresi", "E-posta adresiniz"),
        ) { SiteWords.ADDRESS.matches(it) }.shouldBeEmpty()
        listOf("E-mail subject", "E-poçt mövzusu", "Почтовый индекс", "Posta kodu").filter(SiteWords.ADDRESS::matches).shouldBeEmpty()
    }

    @Test
    fun `how many are left and how much money is there are read`() {
        val left =
            listOf(
                "7 seats left",
                "In stock: 7",
                "Boş yer: 7",
                "7 yer qalıb",
                "Stokda: 7",
                "Осталось мест: 7",
                "Осталось 7 билетов",
                "В наличии: 7",
                "7 мест осталось",
            ) +
                listOf("Kalan koltuk: 7", "Stokta: 7", "7 adet kaldı", "Son 7 koltuk kaldı", "7 yer kaldı")
        wrong(left) { text ->
            SiteWords.LEFT
                .find(text)
                ?.groupValues
                ?.drop(1)
                ?.firstOrNull(String::isNotEmpty) == "7"
        }.shouldBeEmpty()
        wrong(
            listOf(
                "Balance: 1 250.00",
                "Balans: 1 250.00 AZN",
                "Qalıq: 1 250.00",
                "Баланс: 1 250.00 ₽",
                "Остаток 1 250.00",
                "Bakiye: 1 250.00 TL",
                "Bakiyeniz: ₺1 250.00",
            ),
        ) {
            SiteWords.BALANCE
                .find(it)
                ?.groupValues
                ?.get(1) == "1 250.00"
        }.shouldBeEmpty()
    }

    @Test
    fun `an error message on a page is seen`() {
        wrong(listOf("Error: payment failed", "Xəta: ödəniş alınmadı", "Səhv: ödəniş", "Ошибка: оплата", "Hata: ödeme alınamadı")) {
            PageErrors.shown(it, "").size == 1
        }.shouldBeEmpty()
    }

    @Test
    fun `a site that takes no plus address says so in any of the four`() {
        wrong(
            listOf(
                "Invalid e-mail",
                "E-poçt düzgün deyil",
                "E-poçt keçərsizdir",
                "Некорректный адрес почты",
                "Неверный email",
                "Geçersiz e-posta",
                "E-posta hatalı",
            ),
        ) { PlusAddressRefusal.detect("qa+1@example.test", it) }.shouldBeEmpty()
        PlusAddressRefusal.detect("qa+1@example.test", "E-posta gönderildi") shouldBe false
    }

    @Test
    fun `the name of an action or of a part of the page is not its success`() {
        listOf("Оформление заказа", "Обновление профиля", "Сохранение", "Отправление", "Создание записи", "Добавление товара", "Обновления")
            .filter { SiteWords.DONE.containsMatchIn(it) }
            .shouldBeEmpty()
        listOf("Reset token issued", "Code verified: access granted").filterNot { SiteWords.DONE.containsMatchIn(it) }.shouldBeEmpty()
        listOf(
            "Issued: 12.03.2026",
            "No permission was granted",
            "No refund will be issued",
            "To be issued after review",
            "Not issued yet",
        ).filter { SiteWords.DONE.containsMatchIn(it) }.shouldBeEmpty()
        wrong(listOf("Профиль обновлён", "Заявка создана", "Письма отправлены", "Заказ оформлен.")) {
            SiteWords.DONE.containsMatchIn(it)
        }.shouldBeEmpty()
    }

    @Test
    fun `a job, a debt and a town are not refusals`() {
        listOf("Должность", "Задолженность: 0", "Hatay", "Hatay'a kargo")
            .filter { SiteWords.REFUSAL.containsMatchIn(it) }
            .shouldBeEmpty()
        wrong(listOf("Поле должно быть заполнено", "Пароль должен быть длиннее", "Hatayı düzeltin")) {
            SiteWords.REFUSAL.containsMatchIn(it)
        }.shouldBeEmpty()
    }

    @Test
    fun `days that are left and the last of something shown are no seats`() {
        listOf("Осталось 5 дней", "Осталось: 3 минуты", "Son 10 ürün", "Son 7 gün", "Son 5 adet yorum", "Son 10 bilet", "Son 5 yer")
            .filter { SiteWords.LEFT.containsMatchIn(it) }
            .shouldBeEmpty()
        wrong(listOf("Осталось 7 мест", "Осталось: 7 билетов", "Осталось 7 шт.", "Осталось билетов: 7")) { text ->
            SiteWords.LEFT
                .find(text)
                ?.groupValues
                ?.drop(1)
                ?.firstOrNull { it.isNotEmpty() } == "7"
        }.shouldBeEmpty()
    }

    @Test
    fun `what was not done is a failure in every language`() {
        wrong(
            listOf("Your changes were not saved", "Not saved", "Message could not be sent", "Your message wasn't sent") +
                listOf("Yadda saxlanılmadı", "Müraciətiniz göndərilmədi", "Sifariş qəbul edilmədi", "Göndərilə bilmədi", "Əlavə edilmədi") +
                listOf("Заказ не оформлен", "Сообщение не отправлено") +
                listOf("Sipariş oluşturulamadı", "Mesajınız gönderilemedi", "Kaydedilemedi", "Mesaj gönderilmedi"),
        ) { !SiteWords.DONE.containsMatchIn(it) && SiteWords.REFUSAL.containsMatchIn(it) }.shouldBeEmpty()
        wrong(listOf("Giriş yapılamadı")) { SiteWords.SIGN_IN_REFUSAL.containsMatchIn(it) }.shouldBeEmpty()
    }

    @Test
    fun `a sum that was sent is no time of day`() {
        wrong(
            listOf("Sent 1234.51 to +994501112233.", "Sent #.# to #.", "Received 10.55", "150.00 AZN göndərildi: 150.00") +
                listOf("Отправлено 12.50 ₽", "Gönderildi: 12.50 TL"),
        ) { SiteWords.DONE.containsMatchIn(it) }.shouldBeEmpty()
    }

    @Test
    fun `a time stamp is no success`() {
        wrong(
            listOf(
                "Updated: 12:06",
                "Created 12 March 2026",
                "Added today",
                "Created on March 3, 2026",
                "Added Dec 30",
                "No tasks created yet",
                "Yeniləndi: 12:05",
                "Yaradıldı: 12.03.2026",
                "Sent 12.05.2026",
                "Received: 14:20",
                "Nothing was sent",
            ) +
                listOf("Обновлено: 12:06", "Обновлено 5 минут назад", "Создано сегодня", "Обновлено: ##:##") +
                listOf("Son güncellendi: 12:05", "Oluşturuldu: 12.03.2026"),
        ) { !SiteWords.DONE.containsMatchIn(it) }.shouldBeEmpty()
        wrong(listOf("Sifariş yaradıldı: №125", "Заказ оформлен: 125", "Order created: 125", "Kayıt oluşturuldu.")) {
            SiteWords.DONE.containsMatchIn(it)
        }.shouldBeEmpty()
    }

    @Test
    fun `a choice in a filter, an empty list and an offer are not refusals`() {
        listOf("Kateqoriya seçin", "Seçin", "Выберите город", "Требуется водитель", "Скидка не более 10%", "Отзывы пока не добавлены")
            .plus(
                listOf(
                    "Мы обязательно свяжемся с вами",
                    "Lütfen bekleyin",
                    "Sonuç bulunamadı",
                    "Heç nə tapılmadı",
                    "Gereklilikler",
                    "Hatasız",
                    "Zorunlu değil",
                    "Məcburi deyil",
                ).plus(listOf("Пока ничего не добавлено", "Henüz mesaj gönderilmedi", "Hələ tapşırıq yaradılmadı")),
            ).filter { SiteWords.REFUSAL.containsMatchIn(it) }
            .shouldBeEmpty()
    }

    @Test
    fun `the fields of a form are known by their words in Turkish too`() {
        fun field(label: String) = FormField(selector = "#a", label = label, type = "text", optional = false)
        wrong(listOf("Kullanıcı adı", "E-posta", "E-poçt", "Логин")) {
            FormValues.signsUp(listOf(field(it), FormField(selector = "#b", label = "Şifre", type = "password", optional = false)))
        }.shouldBeEmpty()
        wrong(listOf("Tutar", "Məbləğ", "Сумма")) { FormValues.money(listOf(field(it))) != null }.shouldBeEmpty()
        wrong(listOf("Adet", "Fiyat", "Miktar", "Yaş", "Количество")) { FormValues.kindOf(field(it)) == "number" }.shouldBeEmpty()
        listOf("Yaşadığınız şehir", "Yaşayış yeri").filter { FormValues.kindOf(field(it)) != "text" }.shouldBeEmpty()
        FormValues.kindOf(field("Почтовый индекс")) shouldBe "post code"
    }

    @Test
    fun `a sorting by price, name or time is known in Turkish too`() {
        listOf(
            "Yenidən köhnəyə",
            "Yeniden eskiye",
            "Ən yeni",
            "En yeni",
        ).map { SortWish.of(it)?.way to SortWish.of(it)?.by }.toSet().size shouldBe
            1
        listOf("Köhnədən yeniyə", "Eskiden yeniye", "Ən köhnə").map { SortWish.of(it)?.way to SortWish.of(it)?.by }.toSet().size shouldBe 1
        (SortWish.of("Yeniden eskiye")?.way == SortWish.of("Eskiden yeniye")?.way) shouldBe false
        listOf("Fiyat: artan", "En düşük fiyat", "Ucuzdan pahalıya", "Artan fiyat").filter { SortWish.priceWay(it) == null }.shouldBeEmpty()
        listOf("Fiyat: azalan", "En yüksek fiyat", "Pahalıdan ucuza").filter { SortWish.priceWay(it) == null }.shouldBeEmpty()
    }

    @Test
    fun `a pattern stays quick on a long run of the same letters or dots`() {
        val started = System.nanoTime()
        for (text in listOf("balans".repeat(8000), "bakiye".repeat(8000), "свободн".repeat(8000), "lütfen ".repeat(8000))) {
            listOf(SiteWords.BALANCE, SiteWords.LEFT, SiteWords.REFUSAL, SiteWords.DONE).forEach { it.containsMatchIn(text) }
        }
        ((System.nanoTime() - started) / 1_000_000_000 < 5) shouldBe true
    }

    @Test
    fun `money and dates are read as each language writes them`() {
        for (written in listOf("1,250.50 AZN", "1.250,50 TL", "1\u00a0250,50 ₽", "1\u202f250,50 ₽", "₺1.250,50")) {
            withClue(written) { MoneyTexts.amounts(written).map { PageTotals.plain(it.value!!) } shouldBe listOf("1250.5") }
        }
        ListValues.numbers(listOf("1\u00a0250 ₽", "3\u00a0000 ₽")).map { row -> row.map { it.toInt() } } shouldBe listOf(listOf(1250, 3000))
        val days =
            listOf(
                "12 March 2026",
                "12 mart 2026",
                "12 марта 2026 г.",
                "12 Mart 2026",
            ).map { ListValues.dates(listOf(it)) }
        days.toSet().size shouldBe 1
        days.first().size shouldBe 1
        ListValues.dates(listOf("3 Ağustos 2026")) shouldBe ListValues.dates(listOf("3 августа 2026"))
        wrong(listOf("2 days ago", "2 gün əvvəl", "2 дня назад", "2 gün önce")) { ListValues.speaksOfTime(it) }.shouldBeEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Nothing was saved",
            "Not yet completed",
            "No changes were saved",
            "It has not been successfully saved",
            "Not successful",
            "Heç nə saxlanılmadı",
            "Uğurla tamamlanmadı",
            "Ничего не сохранено",
            "Не был ещё отправлен",
            "Не успешно",
            "Hiçbir şey kaydedilmedi",
            "Başarıyla tamamlanmadı",
            "Başarılı değil",
        ],
    )
    fun `a word of success turned round is no success`(line: String) {
        SiteWords.DONE.containsMatchIn(line) shouldBe false
    }

    @ParameterizedTest
    @ValueSource(
        strings = ["Your changes were saved", "Saved successfully", "Uğurla tamamlandı", "Успешно сохранено", "Başarıyla kaydedildi"],
    )
    fun `and the same words alone are one`(line: String) {
        SiteWords.DONE.containsMatchIn(line) shouldBe true
    }
}
