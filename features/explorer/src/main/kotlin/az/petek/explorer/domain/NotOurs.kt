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

/**
 * Forms a draft never sends because of what was there before the run: text somebody wrote, the settings of the whole site and
 * the sign-in data of the account in use. What a tester adds can be deleted afterwards; what it overwrites is gone. A
 * connection to another service (a webhook) is left alone too: once saved, it sends the site's data out on its own, long after
 * the run. The owner may still write such a step by hand.
 */
object NotOurs {
    /** Why [form] of the page [urlPattern] is left alone, or null when it may be sent. */
    fun reason(
        form: FormModel,
        urlPattern: String,
    ): String? {
        val where = "$urlPattern ${form.purpose}"
        return when {
            form.kind in GATES || FormClassifier.READING_FORMS.any { form.purpose.startsWith(it) } -> null
            connects(form, urlPattern) -> "it would leave a connection that sends the site's data to an outside address"
            changesOwnAccount(form, where) -> "it changes the sign-in data of the account in use"
            overwrites(form, where) -> "it would write over a text that was there before the run"
            LinkPolicy.isAdminPage(urlPattern) && Keywords.containsStem(where, SETTINGS) -> "it changes the settings of the whole site"
            else -> null
        }
    }

    /** A webhook, an integration, a callback address: by the address of the page, or by what its form asks for. */
    private fun connects(
        form: FormModel,
        urlPattern: String,
    ): Boolean {
        val asksForText = form.fields.any { it.type in TYPED }
        val names = form.fields.joinToString(" ") { "${it.label} ${it.name}" }
        return asksForText &&
            (
                Keywords.containsStem("${form.purpose} $names", CONNECTS) ||
                    urlPattern.split('/').any { segment ->
                        Keywords.fold(Keywords.readable(segment)) in CONNECTING_PAGES || segment.substringAfterLast('-') == COPIES ||
                            Keywords.containsStem(segment, CONNECTS)
                    }
            )
    }

    /** A new password, user name or e-mail address of the account in use would lock the rest of the run out of it. */
    private fun changesOwnAccount(
        form: FormModel,
        where: String,
    ): Boolean =
        (form.kind != ActionKind.CREATE && form.fields.any { it.type == "password" }) ||
            (
                Keywords.containsStem(where, OWN_ACCOUNT) &&
                    form.fields.any { it.type == "email" || saysWho("${it.name} ${it.label}") }
            )

    private fun saysWho(words: String): Boolean =
        Keywords.containsStem(words, WHO) || WHO_PHRASES.any { Keywords.containsPhrase(words, it) }

    /** A form for something new may come with a suggestion in it (a title, a branch); one that edits shows what is kept. */
    private fun overwrites(
        form: FormModel,
        where: String,
    ): Boolean =
        form.fields.any { it.prefilled } &&
            (
                Keywords.containsStem(where, EDITS) ||
                    (
                        !Keywords.containsStem(where, NEW) &&
                            (form.kind == ActionKind.UPDATE || Keywords.containsStem(form.submitSelector.orEmpty(), EDITS + SAVES))
                    )
            )

    private val TYPED = setOf("text", "url", "textarea", "password", "email")
    private val CONNECTS = setOf("webhook", "webhooks", "callback", "вебхук")
    private val CONNECTING_PAGES =
        setOf("hooks", "integrations", "integration", "connectors") +
            setOf("inteqrasiya", "inteqrasiyalar", "интеграция", "интеграции", "entegrasyon", "entegrasyonlar")

    /** Copies of what the site holds, sent on to another address, whatever stands before the word. */
    private const val COPIES = "mirrors"
    private val GATES = setOf(ActionKind.LOGIN, ActionKind.REGISTER)
    private val OWN_ACCOUNT =
        setOf("profile", "account", "settings", "preferences") +
            setOf("profil!", "profili!", "profilim", "hesab!", "hesabı!", "hesabım", "ayarlar", "tənzimləmə", "cont") +
            setOf("профиль", "профиля!", "профиле!", "аккаунт", "настро", "учетн", "hesap!", "profiliniz", "profilin", "tercihler")
    private val WHO =
        setOf("username", "login", "email", "mail", "istifadəçi", "логин", "почта", "почты", "kullanıcı", "eposta", "utilizator")

    /** `posta` and `poçt` alone are the post, as in a postcode; the word before may also be written with a case ending. */
    private val WHO_PHRASES = listOf("e posta", "e postanız", "e postanızı", "e poçt", "e poçtunuz", "e poçtu", "эл почта")
    private val SETTINGS =
        setOf(
            "settings",
            "config",
            "configuration",
            "preferences",
            "ayarlar",
            "tənzimləmə",
            "настро",
            "конфигурац",
            "yapılandırma",
            "setări",
        )
    private val NEW =
        setOf(
            "new",
            "create",
            "add",
            "yeni",
            "yarat",
            "əlavə",
            "новый",
            "новая",
            "новое",
            "создать",
            "создание",
            "добавить",
            "oluştur",
            "ekle",
            "nou",
            "adaugă",
        )
    private val EDITS =
        setOf(
            "edit",
            "settings",
            "redaktə",
            "düzəliş",
            "редактир",
            "изменить",
            "düzenle",
            "değiştir",
            "editează",
            "modifică",
            "bearbeiten",
            "modifier",
            "editar",
        )
    private val SAVES =
        setOf(
            "update",
            "save",
            "commit",
            "change",
            "yenilə",
            "saxla",
            "dəyiş",
            "сохранить",
            "обновить",
            "изменить",
            "kaydet",
            "güncelle",
            "salvează",
            "speichern",
            "guardar",
        )
}
