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

/**
 * Words of sites that code reads to tell what a site answered, in English, Azerbaijani, Russian and Turkish; where a
 * wrong reading would be a false alarm, some words of other languages stand beside them. [RegexOption.IGNORE_CASE] also
 * matches the dotted and dotless capitals of Azerbaijani and Turkish (`XƏTA`, `GEÇERSİZ`), but `\b` knows Latin letters
 * without marks only, so the border of any other word is written as `(?<!\p{L})` and `(?!\p{L})`.
 */
internal object SiteWords {
    /** How sites in other languages turn a form down. */
    private const val OTHER_REFUSALS =
        "eroare|incorect|obligatori|completa[tț]i|introduce[tț]i|nu (coincid|este|exist|poate)|" +
            "fehler|ungültig|pflichtfeld|bitte|erreur|invalide|obligatoire|veuillez|" +
            "obligatorio|inválid|errore|błąd|wymagane|nieprawidł"

    /** Words of failure that hold a word of success in them: "unsuccessful", "uğursuz", "başarısız". */
    private const val FAILURES =
        "unsuccessful|uğursuz|alınmadı|mümkün olmadı|неуспешн|безуспешн|не удалось|не удал[её]н|" +
            "не (?:был[аио]? )?(?:сохран[её]н|отправлен|создан|добавлен|принят)|başarısız"

    /** "Error" in Turkish, which the town of Hatay also begins with. */
    private const val HATA = "(?<!\\p{L})hata(?!y(?!\\p{L}))"

    /** What a site says when it did what it was asked. */
    val DONE =
        Regex(
            "(?<!un)success|thank you|thanks|\\b(saved|sent|received|created|completed|confirmed|submitted|added|booked|done)\\b|" +
                "uğur(?!suz)|təşəkkür|saxlan(?:ıl)?dı|göndərildi|qəbul (?:edildi|olundu)|yaradıldı|tamamlandı|yeniləndi|" +
                "əlavə (?:edildi|olundu)|" +
                "(?<!не|без)успешн|спасибо|(?<!\\p{L})готово(?!\\p{L})|" +
                "(?<!не |не был |не была |не было |не были )" +
                "(?:сохран[её]н|отправлен|создан|добавлен|обновл[её]н|оформлен|принят)[аоы]?(?!\\p{L})|" +
                "başarı(?!sız)|teşekkür|kaydedildi|gönderildi|oluşturuldu|eklendi|güncellendi|alındı(?!ğ)|" +
                "efectuat|succes(?!s)|mul[tț]umi|salvat|trimis|erfolgreich|gespeichert|danke|" +
                "réussi|merci|enregistré|éxito|gracias|guardad|successo|grazie|sukces|zapisano",
            RegexOption.IGNORE_CASE,
        )

    /** What a page says to somebody who is signed in. */
    val SIGN_OUT =
        Regex(
            "log ?out|sign ?out|log ?off|(?<!\\p{L})(?:çıxış|çıx|выйти|выход|çıkış|çık|oturumu kapat)(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )

    /** How sites turn a form down without a status that says so. */
    val REFUSAL =
        Regex(
            "error|invalid|required|must |cannot|can't|can not|not valid|missing|failed|please (enter|fill|provide|type|select)|" +
                "xəta|səhv|düzgün deyil|yanlış|etibarsız|yazın|yazmalı|doldur|daxil edin|daxil olunmalı|seçin|vacib|mütləq|məcburi|" +
                "tələb olunur|olmalıdır|boş ola|boş qal|" +
                "ошибк|неверн|неправильн|некоррект|недопустим|обязат|заполните|введите|укажите|выберите|требуется|" +
                "(?<!\\p{L})долж(?:ен|на|но|ны)(?!\\p{L})|не может быть|не менее|не более|слишком|" +
                "$HATA|geçersiz|zorunlu|gerekli|lütfen|boş bırak|girin|giriniz|$FAILURES|$OTHER_REFUSALS",
            RegexOption.IGNORE_CASE,
        )

    /** What was sent waits for somebody or something. */
    val PENDING =
        Regex(
            "pending|approv|confirm your|will be confirmed|təsdiq|gözləyir|gözləmə|ожида|подтвержд|на рассмотрении|" +
                "(?<!\\p{L})onay|bekliyor|beklemede",
            RegexOption.IGNORE_CASE,
        )

    /** How sites turn a sign-in down; also what they ask for before they decide. */
    val SIGN_IN_REFUSAL =
        Regex(
            "error|invalid|incorrect|wrong|required|unknown|denied|failed|" +
                "not (found|match|valid|recogni)|n't (match|exist|recogni|find)|" +
                "unable|no (such )?(user|account)|try again|attempts|locked|blocked|captcha|robot|verif|" +
                "please (enter|fill|provide|type)|" +
                "xəta|səhv|yanlış|düzgün deyil|tapılmadı|mövcud deyil|uyğun|yenidən cəhd|bloklan|daxil edin|doldur|vacib|mütləq|kod|" +
                "ошибк|неверн|неправильн|не найден|не существует|не совпада|попыт|попробуйте|заблок|введите|заполните|код|" +
                "$HATA|geçersiz|zorunlu|lütfen|bulunamadı|eşleşm|tekrar dene|kilitlen|engellen|girin|$FAILURES|$OTHER_REFUSALS",
            RegexOption.IGNORE_CASE,
        )

    /** The whole text of a link to the next part of a list. */
    val NEXT =
        Regex(
            "(?:(?:next|older)(?: page)?|növbəti(?: səhifə)?|sonrakı(?: səhifə)?|irəli|" +
                "следующ\\p{L}*(?: страница)?|далее|впер[её]д|sonraki(?: sayfa)?|ileri|2)(?:\\s*[›»→>]+)?|[›»→>\\s]+",
            RegexOption.IGNORE_CASE,
        )

    /** A label that asks for nothing but an address: "E-mail subject" takes any text. */
    val ADDRESS =
        Regex(
            "(?:(?:(?:your|work|contact|sizin) )?(?:e-?mail|e-?poçt)(?: address| ünvanı(?:nız)?)?|" +
                "(?:ваша )?(?:электронная |эл\\. ?)?почта|адрес (?:электронной |эл\\. ?)?почты|e-?posta(?: adresi(?:niz)?)?)[\\s*:]*",
            RegexOption.IGNORE_CASE,
        )

    private const val FEW = "(\\d{1,6})(?![\\d.,%])"

    /** How many of something the page says are left: the number is in the one group that is not empty. */
    val LEFT =
        Regex(
            "(?:(?:free|available|remaining) (?:seats|places|spots|tickets|rooms)|" +
                "(?:seats|places|spots|tickets|items|rooms) (?:left|available|remaining)|in stock|" +
                "boş yer\\p{L}*|qalan yer\\p{L}*|qalan say|stokda|" +
                "свободн\\p{L}* мест\\p{L}*|осталось (?:мест|билетов|штук)|в наличии|" +
                "(?:kalan|boş) (?:yer|koltuk|bilet|oda|ürün|adet|stok)\\p{L}*|stokta)\\s*[:–-]?\\s*$FEW|" +
                "(?<![\\d.,])$FEW\\s*(?:(?:seats|places|spots|tickets|items|rooms|pcs|pieces)? ?" +
                "(?:left|available|remaining|in stock)\\b|" +
                "(?:boş yer|yer qalıb|yer var|ədəd qalıb|bilet qalıb)|" +
                "(?:свободн\\p{L}* мест|мест осталось|билет\\p{L}* осталось|шт\\p{L}*\\.? в наличии)|" +
                "(?:(?:yer|koltuk|bilet|oda|ürün|adet) kaldı))|" +
                "осталось[\\s:]*$FEW\\s*(?:мест|билет|шт)|" +
                "(?<!\\p{L})son $FEW (?:yer|koltuk|bilet|oda)(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )

    /** "Balance: 1 250.00", also with the amount on the next line. */
    val BALANCE =
        Regex(
            "(?:balance|balans\\p{L}*|qalıq|баланс|остаток|bakiye\\p{L}*)[\\s:–-]{0,4}(?:[$€₼£₽₺]|AZN|USD|EUR|TL)?\\s?" +
                "(\\d{1,3}(?:[  ,.]\\d{3})+(?:[.,]\\d{1,2})?|\\d+(?:[.,]\\d{1,2})?)(?![\\d%])",
            RegexOption.IGNORE_CASE,
        )
}
