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

import az.petek.browser.domain.EndingWords

/**
 * The one answer to "may this form be sent" that everybody asks: whoever writes trials for it, tries it while exploring or
 * writes a step of a draft that sends it.
 */
object MaySend {
    /**
     * Why [form] of the page [urlPattern], seen by [reachableBy], is sent by nobody, or null when it may be. [says] are more
     * words about it, such as the name of the action it stands for.
     */
    fun refusal(
        form: FormModel,
        urlPattern: String,
        reachableBy: Set<String>,
        vararg says: String,
    ): String? {
        val texts = arrayOf(form.purpose, form.submitSelector.orEmpty(), form.actionPath.orEmpty(), form.opener.orEmpty(), *says)
        return when {
            isOpenAdminPage(urlPattern, reachableBy) -> {
                "it is on an administration page open to everybody"
            }

            LinkPolicy.looksIrreversible(*texts) -> {
                "it deletes or closes something for good"
            }

            cancels(*texts) -> {
                CANCELS
            }

            else -> {
                NotOurs.reason(form, urlPattern)
            }
        }
    }

    const val CANCELS = "it cancels an order, a subscription or something else, or ends a session"

    /**
     * Whether one of [texts] (a button, its form, the address it sends to) cancels, ends or gives back something. No draft presses
     * such a button on what it did not make; the "Cancel" beside a "Save" is no button that sends ([FormClassifier.mainButton]).
     */
    fun cancels(vararg texts: String): Boolean = texts.any { EndingWords.cancels(it) || saidBy(it).any(EndingWords::cancelsAnything) }

    /** The words of a button in [text]: the name in a selector or a purpose, the last part of an address, else all of it. */
    private fun saidBy(text: String): List<String> {
        val named = NAMED.findAll(text).map { match -> match.groupValues.drop(1).first { it.isNotEmpty() } }.toList()
        return named.ifEmpty { listOf(text) }.map { GLUED.replace(lastPart(it), " ") }
    }

    private fun lastPart(text: String): String =
        if (text.startsWith("/")) text.split('/').lastOrNull { it.isNotEmpty() && it != UrlPatterns.ID }.orEmpty() else text

    private val NAMED = Regex("\"([^\"]+)\"|(?<=form )'(.+)'")
    private val GLUED = Regex("(?<=\\p{Ll})(?=\\p{Lu})")

    private val DECIDES = setOf(ActionKind.ASSIGN, ActionKind.APPROVE, ActionKind.REJECT)

    /**
     * Whether something of the [kind], which says [texts], decides about a thing: approves, rejects, hands on or closes it. A
     * comment beside "Approve" makes a form of another kind of it, so its own words count whatever the kind; "Təsdiqlə" beside
     * the code of an e-mail and "Accept" on a sign-up are the user's own.
     */
    fun decides(
        kind: ActionKind,
        vararg texts: String,
    ): Boolean =
        kind in DECIDES || (kind == ActionKind.UPDATE && texts.any { Keywords.containsStem(it, EndingWords.CLOSES) }) ||
            (
                kind !in GATES && texts.none { text -> FormClassifier.READING_FORMS.any(text::startsWith) } &&
                    texts.flatMap(::saidBy).any(FormClassifier::decides)
            )

    /**
     * Whether nobody can tell that a form of the [kind] on the page of one thing ([urlPattern]) only adds something to it: "Suspend"
     * or "Mark as paid" beside a comment does something to the thing. [says] is the button's name.
     */
    fun mayChangeTheThing(
        kind: ActionKind,
        urlPattern: String,
        says: String,
    ): Boolean =
        (kind == ActionKind.CREATE || kind == ActionKind.SUBMIT) && UrlPatterns.ID in urlPattern &&
            FormClassifier.READING_FORMS.none(says::startsWith) &&
            saidBy(says).none {
                (Keywords.containsStem(it, ADDS) || SIGNS_UP.containsMatchIn(it)) && !DEED.containsMatchIn(it) &&
                    !MOVES.containsMatchIn(it)
            }

    /** Words of adding and sending that do something to the thing or to its owner all the same. */
    private val DEED =
        Regex(
            "check[- ]?(?:in|out)\\b|\\b(?:un)?enroll? (?:out|off)|(?:black|block|ban|deny) ?-?list|strike|penalt|warning|invoice|" +
                "reminder|refund|credit note|trash|archiv|recycle|spam|password|(?<!\\p{L})(?:un)?ban(?:ned)?(?!\\p{L})|" +
                "block(?:ed)?(?!\\p{L})|suspen|\\band (?:close|resolve)|\\bas (?:solved|resolved|closed|done|paid)|" +
                "\\bfor approval|\\bback\\b|\\bpay|\\bbuy|purchas|place (?:the |my |your )?order|order now|ödə|satın al|sifariş et|" +
                "купить|оплат|заказать|öde(?!v)|sipariş ver|" +
                "və (?:bağla|həll)|təsdiqə|(?<!\\p{L})geri(?!\\p{L})|и закрыть|обратно|на (?:согласование|утверждение)|ve kapat|onaya|" +
                "arxiv|zibil|səbətə göndər|(?<!\\p{L})blok(?:a|la\\p{L}*)?(?!\\p{L})|qadağa|parol|şifrə|" +
                "архив|мусор|спам|парол|(?<!\\p{L})(?:бан(?:лист)?|блок)(?!\\p{L})|блокир|arşiv|yasak|çöp|şifre|engel|" +
                "qara siyahı|faktura|xəbərdarlıq|cərimə|" +
                "ч[её]рный список|штраф|предупрежд|сч[её]т|kara liste|fatura|uyarı|ceza",
            RegexOption.IGNORE_CASE,
        )

    private val SIGNS_UP = Regex("\\bsign ?up\\b", RegexOption.IGNORE_CASE)

    /**
     * What is added or sent "to" somewhere is the thing itself, and no list names every place ("to bin", "в мусор"). A cart, a list
     * to remember things by and a comparison are the tester's own.
     */
    private val MOVES =
        Regex(
            "\\b(?:add|send|submit)(?: this| it)? to " +
                "(?!(?:the |my |your )?(?:(?:shopping )?cart|calendar|basket|bag|wish ?list|favou?rites|list|compar))|" +
                "(?<!\\p{L})отправить (?:в|на) |(?<!\\p{L})добавить (?:в|на) (?!(?:корзин|календар|избранн|список|сравнен|закладк))|" +
                "(?<!\\p{L})(?!(?:səbətə|sevimlilərə|seçilmişlərə|siyahıya|müqayisəyə) )\\p{L}+(?:lərə|lara|ivə|ibə) " +
                "(?:əlavə|göndər)|" +
                "(?<!\\p{L})(?!(?:sepete|favorilere|listeye|karşılaştırmaya|dosya) )\\p{L}+(?:lere|lara|suna|sına) (?:ekle|gönder)",
            RegexOption.IGNORE_CASE,
        )

    /** What only adds something beside the thing, or takes part in it; everything else is left alone. */
    private val ADDS =
        setOf(
            "add",
            "new",
            "create",
            "save",
            "send",
            "submit",
            "post!",
            "comment",
            "reply",
            "answer",
            "ask!",
            "review",
            "rate!",
        ) +
            setOf(
                "register",
                "join!",
                "apply!",
                "book!",
                "reserve!",
                "upload",
                "attach",
                "calculate",
                "check!",
                "search",
                "find!",
                "log!",
                "enter!",
            ) +
            setOf(
                "əlavə",
                "yarat",
                "yeni",
                "göndər",
                "yaz!",
                "şərh",
                "cavab",
                "qeydiyyat",
                "qoşul",
                "yadda",
                "hesabla",
                "yoxla",
                "axtar",
                "yazıl!",
                "bron!",
                "bronla",
                "rezerv!",
                "rezervasiya",
            ) +
            setOf("добавить", "создать", "новый", "новая", "отправить", "написать", "ответить", "коммент", "отзыв", "записаться") +
            setOf("регистр", "зарегистр", "сохранить", "рассчитать", "проверить", "найти", "участвовать", "забронировать") +
            setOf(
                "ekle",
                "oluştur",
                "gönder",
                "yorum",
                "yanıtla",
                "cevap",
                "kaydet",
                "kayıt",
                "katıl",
                "başvur",
                "hesapla",
                "ara!",
                "rezervasyon",
                "rezerve!",
            )

    private val GATES = setOf(ActionKind.LOGIN, ActionKind.REGISTER)

    /** A page where the site is run, though anybody may open it: its forms change the site for everyone. */
    fun isOpenAdminPage(
        urlPattern: String,
        reachableBy: Set<String>,
    ): Boolean = SiteModelAccumulator.ANONYMOUS in reachableBy && LinkPolicy.isAdminPage(urlPattern)

    /** Why the fields of [form] cannot be filled in by their selectors, or null when they can. */
    fun mixUp(
        form: FormModel,
        page: PageModel,
    ): String? = "its fields cannot be told apart on the page".takeIf { !isAddressable(form) || isMistakable(form, page) }

    /** Whether every field of [form] has a selector of its own; the choices of one question share a name. */
    fun isAddressable(form: FormModel): Boolean =
        form.fields.filter { it.type != "radio" }.let { fields -> fields.distinctBy { it.selector }.size == fields.size }

    /** Whether a field of [form] has only its type to go by while another form of the [page] has one like it. */
    fun isMistakable(
        form: FormModel,
        page: PageModel,
    ): Boolean {
        val others =
            page.forms
                .filter { it.key != form.key && it.opener == form.opener }
                .flatMap { it.fields }
                .map { it.selector }
        return form.fields.any { BY_TYPE.matches(it.selector) && it.selector in others }
    }

    private val BY_TYPE = Regex("[a-z]+\\[type=\"[^\"]*\"]")
}
