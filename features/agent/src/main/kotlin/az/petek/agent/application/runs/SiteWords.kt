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
            "există deja|" +
            "fehler|ungültig|pflichtfeld|bitte|erreur|invalide|obligatoire|veuillez|" +
            "obligatorio|inválid|errore|błąd|wymagane|nieprawidł"

    /** Something was not done; after "yet" ("Hələ mesaj göndərilmədi") it is an empty list and no failure. */
    private const val NOT_DONE =
        "(?<!(?:пока|ещ[её]|hələ|henüz)(?!\\p{L})[^.\\n]{0,40})(?:" +
            "не (?:был[аио]? )?(?:сохран[её]н|отправлен|создан|добавлен|принят|оформлен|обновл[её]н)|" +
            "(?:saxlan(?:ıl)?|göndəril|yaradıl|tamamlan|yenilən(?:il)?|(?:qəbul|əlavə) (?:edil|olun))m[aə]d[ıi]|" +
            "(?:kaydedil|gönderil|oluşturul|eklen|güncellen|alın|tamamlan|yapıl)[ae]?m[ae]d[ıi])"

    /** Words of failure that hold a word of success in them: "unsuccessful", "uğursuz", "başarısız". */
    private const val FAILURES =
        "unsuccessful|(?:could|was|were|has|have)(?: not|n['’]t) (?:be |been )?(?:saved|sent|received|created|submitted|added|booked)|" +
            "not saved|couldn['’]t|unable to|uğursuz|alınmadı|mümkün olmadı|başarısız|неуспешн|безуспешн|" +
            "не удалось|не удал[её]н|невозможно|bilmədi|$NOT_DONE"

    /** No day and no hour follows, but for those written with dots alone. */
    private const val NO_DAY =
        "(?! yet)(?![\\s:–-]*(?:on |at )?(?:(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|" +
            "dec)\\p{L}{0,7}\\.? [\\d#]|\\p{L}{3,10} (?:20\\d\\d|####)|" +
            "[\\d#]{1,4}[:/-][\\d#]|[\\d#]+ \\p{L}+ (?:[\\d#]{4}|ago|əvvəl|назад|önce)|" +
            "(?:today|yesterday|just now|bu ?gün|dünən|dün|сегодня|вчера|только что|az önce)(?!\\p{L})))"

    /** A time after "Обновлено" or "Created" tells when, not that something was done just now; digits may stand as `#`. */
    private const val NO_TIME = "(?![\\s:–-]*(?:on |at )?[\\d#]{1,4}\\.[\\d#])$NO_DAY"

    /** The same behind a word that is also said of money: "Sent 12.50" names the sum, "Sent 12.05.2026" the day. */
    private const val NO_TIME_BUT_A_SUM = "(?![\\s:–-]*(?:on |at )?[\\d#]{1,4}\\.[\\d#]{1,4}\\.[\\d#])$NO_DAY"

    /** "Error" in Turkish, which the town of Hatay also begins with. */
    private const val HATA = "(?<!\\p{L})hata(?!s[ıi]z|y(?!\\p{L}))"

    /** Words before a word of success that turn it round: "Nothing was saved", "Not yet completed", "No changes were sent". */
    private const val NOTHING =
        "(?:not|n['’]t|never|without|nothing|(?<!\\p{L})no \\p{L}{1,20})(?: yet)?" +
            "(?: (?:was|were|is|are|has|have|be|been))?(?: yet)?(?: been)?(?: \\p{L}{1,12}ly)? "

    /** The same behind it: "Uğurla tamamlanmadı", "Başarılı değil". */
    private const val WAS_NOT = "\\p{L}{0,8}\\s+(?:\\p{L}{1,20}\\s+)?(?:deyil|değil|\\p{L}{1,20}m[aəe](?:d[ıi]|y[ıi]b|m[ıi]ş))(?!\\p{L})"

    /** What a site says when it did what it was asked. */
    val DONE =
        Regex(
            "(?<!un|$NOTHING)success|thank you|thanks|" +
                "\\b(?<!$NOTHING)" +
                "(?:(?:saved|created|completed|confirmed|submitted|added|booked|done|filed|placed|scheduled|" +
                "(?<!(?:will|to|can|cannot|may|must) be )(?:issued|granted)|" +
                "(?:been|successfully) (?:updated|changed|renamed|removed|deleted))\\b$NO_TIME|" +
                "(?:sent|received)\\b$NO_TIME_BUT_A_SUM)|göndərildi$NO_TIME_BUT_A_SUM|" +
                "uğur(?!suz|$WAS_NOT)|təşəkkür|" +
                "\\b(?<!$NOTHING)ready\\b(?! in)|(?<!\\p{L})hazırdır|" +
                "(?:saxlan(?:ıl)?dı|yaradıldı|tamamlandı|yeniləndi)$NO_TIME|qəbul (?:edildi|olundu)|" +
                "əlavə (?:edildi|olundu)$NO_TIME|" +
                "(?<!не|не |без)успешн|спасибо|(?<!\\p{L})готов[аоы]?(?!\\p{L})|" +
                "(?<!(?:не|ничего)(?: был[аои]?)?(?: ещ[её])?(?: полностью)? )" +
                "(?:(?:сохран[её]н|создан|добавлен|обновл[её]н|оформлен|принят)[аоы]?(?!\\p{L})$NO_TIME|" +
                "отправлен[аоы]?(?!\\p{L})$NO_TIME_BUT_A_SUM)|" +
                "başarı(?!sız|$WAS_NOT)|teşekkür|(?:kaydedildi|oluşturuldu|eklendi|güncellendi|alındı(?!ğ))$NO_TIME|" +
                "gönderildi$NO_TIME_BUT_A_SUM|" +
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
            "error|invalid|required|must |cannot|can't|can not|not valid|missing|failed|already (exists?|taken|in use|used)|" +
                "artıq (var|mövcud|istifadə)|" +
                "уже (существ|занят|использ)|zaten (var|mevcut|kullan)|please (enter|fill|provide|type|select)|" +
                "xəta|səhv|düzgün deyil|yanlış|etibarsız|yazın|yazmalı|doldur|" +
                "daxil edin|daxil olunmalı|zəhmət olmasa.{0,40}seçin|vacib(?! deyil)|mütləq|məcburi(?! deyil)|" +
                "tələb olunur|olmalıdır|boş ola|boş qal|" +
                "ошибк|неверн|неправильн|некоррект|недопустим|обязател(?:ен|ьн(?!о(?!\\p{L})))|обязательно(?=\\s*(?:[!.*\\n]|$|для |к ))|" +
                "необходимо заполнить|не заполнено|" +
                "заполните|введите|укажите|пожалуйста,? выберите|" +
                "требуется (?:заполн|указ|ввести|ввод|выбр|имя|значение)|поле требуется|" +
                "(?<!\\p{L})долж(?:ен|на|но|ны)(?!\\p{L})|не может быть|" +
                "не (?:менее|более) \\d+ (?:символ|знак|цифр|букв)|слишком (?:коротк|длинн|больш|мал)|" +
                "$HATA|geçersiz|zorunlu(?! değil)|gerekli(?!li)|lütfen.{0,40}(?:gir|doldur|seç|yaz|belirt)|boş bırak|girin(?!ti)|$FAILURES|$OTHER_REFUSALS",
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
                "$HATA|geçersiz|zorunlu|lütfen.{0,40}(?:gir|doldur|yaz|tekrar)|bulunamadı|eşleşm|tekrar dene|kilitlen|engellen|girin|$FAILURES|$OTHER_REFUSALS",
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

    /** A label that asks for a remark of one's own beside a thing; not a comment, which is written to be sent. */
    val NOTE =
        Regex(
            "(?<!\\p{L})(?:notes?(?! +(?:number|no|title|id)(?!\\p{L}))|remarks?|memo|" +
                "not[aă]|notlar(?:ı(?:m|nız)?)?|not(?:u|umu?|unuzu?)|" +
                "qeyd(?:i(?:mi?|nizi?)?|lər(?:i(?:m|niz)?)?)?|примечани[ея]|заметк[аиу])(?!\\p{L})|^not[\\s*:]*$",
            RegexOption.IGNORE_CASE,
        )

    private const val FEW = "(\\d{1,6})(?![\\d.,:%]|[  ]\\d{3}(?!\\d))"

    /** How many of something the page says are left: the number is in the one group that is not empty. */
    val LEFT =
        Regex(
            "(?:(?:free|available|remaining) (?:seats|places|spots|tickets|rooms)|" +
                "(?:seats|places|spots|tickets|items|rooms) (?:left|available|remaining)|in stock|" +
                "boş yer\\p{L}{0,12}|qalan yer\\p{L}{0,12}|qalan say|stokda|" +
                "свободн\\p{L}{0,12} мест\\p{L}{0,12}|осталось (?:мест|билетов|штук)|в наличии|" +
                "(?:kalan|boş) (?:yer|koltuk|bilet|oda|ürün|adet|stok)\\p{L}{0,12}|stokta)\\s*[:–-]?\\s*$FEW|" +
                "(?<![\\d.,])$FEW\\s*(?:(?:seats|places|spots|tickets|items|rooms|pcs|pieces)? ?" +
                "(?:left|available|remaining|in stock)\\b|" +
                "(?:boş yer|yer qalıb|yer var|ədəd qalıb|bilet qalıb)|" +
                "(?:свободн\\p{L}{0,12} мест|мест осталось|билет\\p{L}{0,12} осталось|шт\\p{L}{0,12}\\.? в наличии)|" +
                "(?:(?:yer|koltuk|bilet|oda|ürün|adet) kaldı))|" +
                "осталось[\\s:]*$FEW\\s*(?:мест|билет|шт)",
            RegexOption.IGNORE_CASE,
        )

    /** "Balance: 1 250.00", also with the amount on the next line. */
    val BALANCE =
        Regex(
            "(?<!\\p{L})(?:balance|balans\\p{L}{0,12}|qalıq|баланс|остаток|bakiye\\p{L}{0,12})[\\s:–-]{0,4}(?:[$€₼£₽₺]|" +
                "AZN|USD|EUR|TL)?\\s?" +
                "(\\d{1,3}(?:[  ,.]\\d{3})+(?:[.,]\\d{1,2})?|\\d+(?:[.,]\\d{1,2})?)(?![\\d%])",
            RegexOption.IGNORE_CASE,
        )
}
