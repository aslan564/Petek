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

package az.petek.campaign.domain

import java.net.URLDecoder
import java.text.Normalizer

/**
 * Pages and buttons that are about people, access, money or messages: what is sent there somebody else feels, pays or reads,
 * so it is no record to try things on. The drafts are written and `record_checks` is run by this one list.
 */
object AboutOthers {
    /** Whether [path] (an address or its pattern) leads to such a page: `/users/new`, `/contact-us`. */
    fun page(path: String): Boolean =
        plain(path).split('/', '#').any { segment -> segment in PAGES || segment.split('-', '_').any { it in ACTS } }

    /** Whether one of [texts] (a button, its selector, what its form is for) says that more is done than a record saved. */
    fun button(vararg texts: String): Boolean = texts.any { BUTTONS.containsMatchIn(JOINED.replace(GLUED.replace(it, " "), " ")) }

    /** An address as people read it, without the marks of its letters: `/İstifadəçilər` and `/istifadeciler` are one page. */
    private fun plain(path: String): String {
        val read = runCatching { URLDecoder.decode(path.replace("+", "%2B"), Charsets.UTF_8) }.getOrDefault(path)
        val lower = read.lowercase().replace('ı', 'i').replace('ə', 'e')
        return Normalizer.normalize(lower, Normalizer.Form.NFD).replace(MARKS, "")
    }

    private val MARKS = Regex("\\p{M}+")
    private val GLUED = Regex("(?<=[a-z])(?=[A-Z])")
    private val JOINED = Regex("[_-]")

    /** What a page does to others, also as a part of its name (`/contact-us`, `/send-message`). */
    private val ACTS =
        listOf("contact", "message", "messages", "invite", "invites", "invitation", "invitations", "feedback") +
            listOf("pay", "payment", "payments", "checkout", "transfer", "transfers", "subscribe", "unsubscribe", "newsletter") +
            listOf("devet", "devetler", "odenis", "odenisler", "kocurme", "kocurmeler", "mesaj", "mesajlar", "elaqe") +
            listOf("davet", "davetler", "odeme", "odemeler", "transferler", "iletisim", "abonelik") +
            listOf("приглашение", "приглашения", "платеж", "платежи", "оплата", "переводы", "сообщение", "сообщения", "контакты")

    /** The whole name only: `/user-stories` and `/account-types` hold records like any other. */
    private val PAGES =
        (
            listOf("users", "user", "members", "admins", "accounts", "roles", "permissions", "webhooks", "hooks", "integrations") +
                listOf("billing", "settings", "tokens", "api-keys", "login", "signin", "register", "signup", "password", "emails") +
                listOf("istifadeciler", "uzvler", "rollar", "icazeler", "пользователи", "участники", "роли") +
                listOf("kullanicilar", "uyeler", "roller", "izinler") + ACTS
        ).map(::plain).toSet()

    /** "Göndər", "Отправить" and "Gönder" alone are how a form of any kind is submitted; with money or a letter they are not. */
    private val BUTTONS =
        Regex(
            "delete|remove|destroy|\\bpay(?:ments?)?\\b|\\bbuy\\b|purchase|checkout|transfer|\\binvit|\\bsend\\b|message|" +
                "\\bcontact (?:us|sales|support|the)\\b|" +
                "(?<!\\p{L})sil(?!\\p{L})|(?<!\\p{L})ödə|köçür|dəvət|(?:pul|məktub\\p{L}*|poçt\\p{L}*) göndər|mesaj|satın al|" +
                "əlaqə saxla|bizimlə əlaqə|" +
                "удалить|оплат|(?<!\\p{L})платеж|перевести|приглас|приглаш|купить|отправить (?:деньги|письмо|перевод|средства)|" +
                "сообщени|связаться|свяжитесь|" +
                "(?<!\\p{L})öde(?!v)|davet|(?:para|posta) gönder|kaldır(?!aç)|bize ulaş|iletişime geç",
            RegexOption.IGNORE_CASE,
        )
}
