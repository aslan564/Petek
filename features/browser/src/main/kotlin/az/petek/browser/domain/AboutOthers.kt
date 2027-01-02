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

package az.petek.browser.domain

/** A form as [AboutOthers] judges it, by whoever read it: from the model of a site or from the page itself. */
data class RecordCandidate(
    /** The address of the page the form stands on, or its pattern. */
    val page: String,
    /** The address the form is sent to, when it is known. */
    val action: String = "",
    /** The words on the button that sends it. */
    val button: String,
    /** What else is said about it: the selector of the button, what the form is for. */
    val says: List<String> = emptyList(),
    /** The button that shows the form, when the page shows it only then. */
    val opener: String = "",
    /** What is typed into it. */
    val fields: List<Asked>,
    /** Whether the page has, or leads to, a list of the things it makes. */
    val listed: Boolean,
) {
    /** A field by all that the page calls it, and its type. */
    data class Asked(
        val words: String,
        val type: String,
        /** What a visitor reads beside it, when that is known. */
        val label: String = words,
    )
}

/**
 * Tells a form that makes a record of the tester's own from one that is about people, access, money or messages: what is sent
 * there somebody else feels, pays or reads. The drafts are written and `record_checks` is run by this one rule. As no list of
 * words names every such form, words alone acquit none: something has to say that a record is made (a button that saves or adds,
 * an address that ends in a word for making, a list of such things).
 */
object AboutOthers {
    /** Why [form] is no record to try things on, or null when it is one. */
    fun refusal(form: RecordCandidate): String? {
        val typed = form.fields.filter { it.type !in CHOSEN }
        return when {
            page(
                form.page,
            ) ||
                page(
                    form.action,
                ) || listOf(form.page, form.action).any(::takesPart) -> "its page is about people, access, money or messages"

            (form.says + form.button + form.opener).any(::doesMore) -> "its button does more than save a record"

            listOf(form.button, form.opener).any { WordMatching.containsStem(split(it), PEOPLE) } -> "it lets somebody in"

            listOf(form.button, form.opener).any { CREDENTIAL.containsMatchIn(split(it)) } -> "it makes a key that lets somebody in"

            listOf(form.button, form.opener).any { TAKES_PART.containsMatchIn(split(it)) } -> "it books a place or joins something"

            typed.any { MESSAGE.containsMatchIn(split(it.words)) && !isNoteOfChange(it, form.fields) } -> "its form writes to somebody"

            typed.any(::isContact) -> "its form asks how to reach somebody"

            !makesRecord(form) -> "nothing on its page says that it makes a record"

            else -> null
        }
    }

    /**
     * Whether what is made on [page] (an address or its pattern), or called by one of [words], brings people together, who hear of it at
     * once: a group, a chat, a meeting. A record of that name is left alone where a thing is built only to try the site.
     */
    fun gathersPeople(
        page: String,
        words: List<String>,
    ): Boolean {
        val place = segments(page).lastOrNull { part -> part.none { it.isDigit() || it == '{' } && part !in MAKING }
        return (words + place.orEmpty()).any { GATHERS.containsMatchIn(WordMatching.fold(split(it))) }
    }

    private val GATHERS =
        Regex(
            "(?<!\\p{L})(?:(?:chat|conversation|group|channel|meeting|call|thread)s?|(?:" +
                listOf("qrup", "söhbət", "kanal", "görüş", "zəng", "чат", "групп", "бесед", "канал", "встреч", "звон")
                    .plus(listOf("sohbet", "grup", "toplantı"))
                    .joinToString("|", transform = WordMatching::fold) + ")\\p{L}*)(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )

    /**
     * "Write a note about this page update": such a line beside what is written is kept with the change and nobody is written to.
     * Alone it is still a message, and so is one that is called a message besides or stands in a form that says whom it reaches. A
     * commit message is not let through: a form with one may change, merge or revert what others wrote. Narrower than what
     * `record_checks` takes for words about a change, as this one lets a form be sent.
     */
    private fun isNoteOfChange(
        field: RecordCandidate.Asked,
        fields: List<RecordCandidate.Asked>,
    ): Boolean =
        fields.count { it.type !in CHOSEN } > 1 && NOTE_OF_CHANGE.containsMatchIn(split(field.words)) &&
            !FOR_WHOM.containsMatchIn(split(field.words)) && fields.none { REACHED.containsMatchIn(split(it.words)) } &&
            !MESSAGE.containsMatchIn(NOTE_OF_CHANGE.replace(split(field.label), " "))

    /**
     * Who leaves an e-mail address or a phone number is answered, booked, invited or written to, whatever the button says ("Записаться",
     * "Save my seat"): such a form is about a person, never a thing of the tester's own.
     */
    private fun isContact(field: RecordCandidate.Asked): Boolean =
        field.type in CONTACT_TYPES || CONTACT.containsMatchIn(split(field.words))

    private fun makesRecord(form: RecordCandidate): Boolean {
        val typed = form.fields.filter { it.type !in CHOSEN }
        val placed = form.listed || segments(form.page).any { it in MAKING || it.substringBefore('-') in MAKING }
        // A comment with nothing beside it but a name is a comment, whatever its button says.
        if (typed.size <= 2 && typed.any { COMMENT.containsMatchIn(split(it.words)) }) return placed
        val said = if (form.button.any(Char::isLetter)) listOf(form.button, form.opener) else form.says + form.opener
        return placed || said.any { WordMatching.containsStem(split(it), SAVES) }
    }

    /** Whether [path] (an address or its pattern) leads to such a page: `/users/new`, `/contactUs`, `/pay.php`. */
    private fun page(path: String): Boolean = segments(path).any { segment -> segment in PAGES || segment.split('-').any { it in ACTS } }

    /** `/rooms/7/book`, `/clubs/join`: the last part books or joins; `/books/new` makes a record. */
    private fun takesPart(path: String): Boolean = segments(path).lastOrNull() in PARTAKING

    /** The parts of an address as people read them: `/contactUs`, `/contact_us` and `/contact-us.php` are one page. */
    private fun segments(path: String): List<String> =
        WordMatching
            .readable(path)
            .split('/', '#', '?')
            .map { WordMatching.fold(GLUED.replace(it.replace(EXTENSION, ""), "-")).replace('_', '-').trim('-') }
            .filter { it.isNotEmpty() }

    /** Whether [text] (a button, its selector, what its form is for) says that more is done than a record saved. */
    private fun doesMore(text: String): Boolean =
        split(text).let { said -> BUTTONS.containsMatchIn(said) || WordMatching.containsStem(said, REACHES) }

    private fun split(text: String): String = JOINED.replace(GLUED.replace(text, " "), " ")

    private val GLUED = Regex("(?<=[\\p{Ll}\\p{N}])(?=\\p{Lu})")
    private val JOINED = Regex("[_-]")
    private val EXTENSION = Regex("\\.[A-Za-z]{2,5}$")
    private val CHOSEN = setOf("checkbox", "radio", "select", "file", "hidden")
    private val CONTACT_TYPES = setOf("email", "tel")

    /** Whoever holds what such a button makes gets into the account or the site; a bare "key" may be one of a map or a translation. */
    private val CREDENTIAL =
        Regex(
            "(?<!\\p{L})(?:tokens?|token[iıuü]|secrets?|credentials?|(?:api|access|ssh|deploy|gpg) keys?|api açar\\p{L}*|токен\\p{L}*|" +
                "(?:api|ssh) ключ\\p{L}*|api anahtar\\p{L}*)(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )

    /** A message in the forms a field is called by; `iletişim` (contact) begins like one. */
    private val MESSAGE =
        Regex("(?<!\\p{L})(?:messages?|msg|mesaj\\p{L}*|сообщени\\p{L}*|ileti(?:niz|n|yi)?)(?!\\p{L})", RegexOption.IGNORE_CASE)
    private val NOTE_OF_CHANGE =
        Regex(
            "(?<!\\p{L})note (?:about|of) (?:this|the) (?:(?:page|document|article|file|text|entry) (?:update|change|edit)|edit|revision)" +
                "(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )
    private val FOR_WHOM = Regex("(?<!\\p{L})(?:to|for)(?!\\p{L})", RegexOption.IGNORE_CASE)
    private val REACHED =
        Regex(
            "(?<!\\p{L})(?:send|notif\\p{L}+|recipients?|audience|e ?mail\\p{L}*|followers?|subscribers?|" +
                "customers?|clients?|users?|members?|people|" +
                "everyone|everybody|team|reviewers?|readers?)(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )
    private val CONTACT =
        Regex(
            "(?<!\\p{L})(?:e ?mail|user ?name|nickname|istifadəçi adı|имя пользователя|kullanıcı adı|phone|telephone|mobile|telefon\\p{L}*|e ?poçt\\p{L}*|e ?posta\\p{L}*|почт\\p{L}*|телефон\\p{L}*)(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )
    private val COMMENT =
        Regex(
            "(?<!\\p{L})(?:comments?|şərh\\p{L}*|rəy\\p{L}*|коммент\\p{L}*|отзыв\\p{L}*|yorum\\p{L}*)(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )

    private fun folded(vararg words: String): Set<String> = words.map(WordMatching::fold).toSet()

    /** What a part of an address is called where something new is made. */
    private val MAKING =
        folded("new", "create", "add", "make", "yeni", "yarat", "yaratmaq", "əlavə", "ekle", "oluştur") +
            folded("новый", "новая", "новое", "создать", "добавить", "novyj", "novaya", "sozdat", "dobavit")

    /** How a button says that it keeps or adds a thing; one that only sends says nothing of the kind. */
    private val SAVES =
        setOf("save", "create", "add", "new", "insert", "publish", "commit", "yarat", "yaradın", "əlavə", "yadda") +
            setOf("yeni", "dərc", "создать", "создайте", "добавить", "добавьте", "сохранить", "новый", "новая", "новое", "опубликовать") +
            setOf("записать!", "oluştur", "ekle", "ekleyin", "kaydet", "yayınla")

    /** What a page does to others, also as a part of its name (`/contact-us`, `/send-message`). */
    private val ACTS =
        folded("contact", "message", "messages", "invite", "invites", "invitation", "invitations", "feedback", "lead", "leads") +
            folded("pay", "payment", "payments", "checkout", "transfer", "transfers", "subscribe", "unsubscribe", "newsletter") +
            folded("sms", "email", "mail", "notification", "notifications", "appeal", "appeals", "request", "quote", "apply") +
            folded("donate", "donation", "donations", "enquiry", "inquiry", "newsletters", "campaigns", "mailing", "mailings") +
            folded("appointment", "appointments", "reservation", "reservations", "booking", "bookings", "reserve", "rsvp") +
            folded("randevu", "randevular", "rezervasiya", "rezervasiyalar", "rezervasyon", "rezervasyonlar", "görüş", "görüşlər") +
            folded("бронирование", "бронирования", "бронь", "запись-на-прием", "complaint", "complaints") +
            folded("dəvət", "dəvətlər", "ödəniş", "ödənişlər", "köçürmə", "köçürmələr", "mesaj", "mesajlar", "əlaqə") +
            folded("bildiriş", "bildirişlər", "müraciət", "müraciətlər", "şikayət", "şikayətlər", "dəstək", "ianə") +
            folded("davet", "davetler", "ödeme", "ödemeler", "transferler", "iletişim", "abonelik", "bildirim", "bildirimler") +
            folded("başvuru", "başvurular", "şikayet", "şikayetler", "destek", "bağış") +
            folded("приглашение", "приглашения", "платеж", "платежи", "оплата", "переводы", "сообщение", "сообщения", "контакты") +
            folded("уведомление", "уведомления", "обращение", "обращения", "жалоба", "жалобы", "поддержка", "отзыв", "отзывы")

    /** The whole name only: `/user-stories`, `/account-types` and `/support-plans` hold records like any other. */
    private val PAGES =
        folded("users", "user", "members", "admins", "accounts", "roles", "permissions", "webhooks", "hooks", "integrations") +
            folded("billing", "settings", "tokens", "api-keys", "login", "signin", "register", "signup", "password", "emails") +
            folded(
                "team",
                "staff",
                "people",
                "employees",
                "support",
                "help",
                "order",
                "orders",
                "review",
                "reviews",
                "application",
                "applications",
            ) +
            folded("istifadəçilər", "üzvlər", "rollar", "icazələr", "sifariş", "sifarişlər", "rəylər", "geri-bildirim", "geri-əlaqə") +
            folded("пользователи", "участники", "роли", "заказ", "заказы", "обратная-связь") +
            folded("kullanıcılar", "üyeler", "roller", "izinler", "sipariş", "siparişler", "yorumlar") + ACTS

    /** What reaches somebody else, as a button names it; stems of [WordMatching.containsStem]. */
    private val REACHES =
        setOf("appointment", "reservation", "reserve", "booking", "seat!", "seats!", "offer!", "rsvp!", "randevu", "rezerv", "бронь!") +
            setOf("заброни", "бронирова", "записаться!", "запишитесь", "görüş!", "görüşü!", "növbə!", "növbəyə!", "növbəsi") +
            setOf("sms!", "email!", "emails!", "notify!", "notification", "application!", "apply!", "review!", "request!", "appeal!") +
            setOf("donate!", "donation", "order!", "complaint", "enquiry", "inquiry", "quote!", "feedback", "comment!", "reply!") +
            setOf("bildiriş", "müraciət", "ərizə", "şikayət", "sorğu!", "sorğunu!", "rəy!", "rəyi!", "rəyini!", "ianə!", "sifariş") +
            setOf("şərh!", "cavab!", "уведомлени", "заявк", "заявлени", "обращени", "жалоб", "отзыв", "запрос", "пожертв", "заказ") +
            setOf("коммент", "ответить!", "bildirim", "başvur", "talep!", "talebi", "şikayet", "yorum", "bağış!", "bağışla", "sipariş")

    private val PARTAKING =
        folded("book", "enroll", "enrol", "join", "attend", "bron", "qoşul", "yazıl", "записаться", "katıl", "kayıt-ol")

    /** "Book room" books and "Add book" does not. */
    private val TAKES_PART =
        Regex(
            "^[^\\p{L}]*book(?!\\p{L})(?! (?:title|name))|" +
                "(?<!\\p{L})(?:enrol|join(?!\\p{L})|attend(?!\\p{L})|bron(?!z)|qoşul|yazıl(?!\\p{L})|" +
                "вступить|присоедин|записаться|участвовать|katıl(?!\\p{L})|kayıt ol)",
            RegexOption.IGNORE_CASE,
        )

    /** Whom a button adds: that gives access, or sends an invitation. */
    private val PEOPLE =
        setOf("user!", "users!", "member!", "members!", "teammate", "admin!", "administrator", "employee", "collaborator", "guest!") +
            setOf("istifadəçi", "üzv!", "üzvü!", "işçi!", "əməkdaş", "пользовател", "участник", "администратор", "сотрудник") +
            setOf("kullanıcı", "üye!", "üyesi!", "yönetici", "çalışan")

    /** "Göndər", "Отправить" and "Gönder" alone are how a form of any kind is submitted; with money or a letter they are not. */
    private val BUTTONS =
        Regex(
            "delete|remove|destroy|\\bpay(?:ments?)?\\b|\\bbuy\\b|purchase|checkout|transfer|\\binvit|\\bsend\\b|message|" +
                "\\bcontact (?:us|sales|support|the)\\b|\\bbook (?:now|an?|my|your|this|online)\\b|" +
                "(?:yer|masa|otaq|vaxt) (?:saxla|ayır|ayırt)|" +
                "(?<!\\p{L})sil(?!\\p{L})|(?<!\\p{L})ödə|köçür|dəvət|(?:pul|məktub\\p{L}*|poçt\\p{L}*) göndər|mesaj|satın al|" +
                "əlaqə saxla|bizimlə əlaqə|" +
                "удалить|оплат|(?<!\\p{L})платеж|перевести|приглас|приглаш|купить|отправить (?:деньги|письмо|перевод|средства)|" +
                "сообщени|связаться|свяжитесь|" +
                "(?<!\\p{L})öde(?!v)|davet|(?:para|posta) gönder|kaldır(?!aç)|bize ulaş|iletişime geç",
            RegexOption.IGNORE_CASE,
        )
}
