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

import java.net.URI

enum class SkipReason {
    /** Not an http(s) page address. */
    NOT_WEB,

    /** Another scheme, host or port than the target: the explorer never leaves the target's origin. */
    OTHER_ORIGIN,

    /** Looks like it ends a session, destroys data or decides something (logout, delete, unsubscribe, approve, …). */
    UNSAFE,

    /** Disallowed by the site's `robots.txt`. */
    ROBOTS,

    /** Closed to testers by whoever opened the site for testing: no step could use the page, so it is not learned. */
    CLOSED,

    /** A machine endpoint (`/api/…`, `/graphql`, the `/test/…` oracle API), not a page. */
    NOT_A_PAGE,

    /** A file download (PDF, archive, image, …). */
    DOWNLOAD,
}

sealed interface LinkVerdict {
    data object Follow : LinkVerdict

    data class Skip(
        val reason: SkipReason,
    ) : LinkVerdict
}

/**
 * Decides which links the explorer may request or open. Only same-origin page addresses are followed; anything that
 * looks like logging out, deleting, unsubscribing, approving or rejecting is never followed, judged by the path (as
 * written and percent-decoded, so `/%C3%A7%C4%B1x%C4%B1%C5%9F` is `/çıxış`) *and* the link text (in English,
 * Azerbaijani, Russian and Turkish), because a GET link can have side effects on a badly built site and the crawl must not change anything.
 */
class LinkPolicy(
    private val origin: SiteOrigin,
    private val robots: RobotsRules = RobotsRules.NONE,
    /** Tells of a raw path, with its query if any, whether testers must keep off it. */
    private val closed: (String) -> Boolean = { false },
) {
    fun verdict(
        url: URI,
        text: String = "",
    ): LinkVerdict {
        val scheme = url.scheme?.lowercase()
        return when {
            scheme != "http" && scheme != "https" -> LinkVerdict.Skip(SkipReason.NOT_WEB)

            !origin.contains(url) -> LinkVerdict.Skip(SkipReason.OTHER_ORIGIN)

            looksUnsafe(
                listOfNotNull(url.rawPath, url.rawQuery, url.rawFragment).joinToString(" "),
                decoded(url),
                text,
            ) -> LinkVerdict.Skip(SkipReason.UNSAFE)

            isMachineEndpoint(url.rawPath.orEmpty()) -> LinkVerdict.Skip(SkipReason.NOT_A_PAGE)

            isDownload(url.rawPath.orEmpty()) -> LinkVerdict.Skip(SkipReason.DOWNLOAD)

            !robots.allows(asked(url)) -> LinkVerdict.Skip(SkipReason.ROBOTS)

            closed(asked(url)) -> LinkVerdict.Skip(SkipReason.CLOSED)

            else -> LinkVerdict.Follow
        }
    }

    private fun asked(url: URI): String = url.rawPath.orEmpty().ifEmpty { "/" } + (url.rawQuery?.let { "?$it" } ?: "")

    /** Path, query and fragment with percent-escapes decoded; empty when the escapes are not valid UTF-8. */
    private fun decoded(url: URI): String =
        runCatching { listOfNotNull(url.path, url.query, url.fragment).joinToString(" ") }.getOrDefault("")

    companion object {
        /**
         * Words that mark a destructive, session-ending or deciding link. Stems of five or more letters also match
         * longer words (`deleted`, `logoutAll`); shorter ones must be whole words (`sil`, `drop`). Words are compared
         * [Keywords.fold]ed, so `ÇIXIŞ` and `cixis` are `çıxış`.
         */
        val UNSAFE_STEMS: Set<String> =
            setOf(
                "logout",
                "logoff",
                "signout",
                "delete",
                "deletion",
                "remove",
                "destroy",
                "erase",
                "purge",
                "drop",
                "unsubscribe",
                "deactivate",
                "revoke",
                "terminate",
                "wipe",
                "truncate",
                "çıxış",
                "sil",
                "silin",
                "silmək",
                "ləğv",
                "удали",
                "удалени",
                "удаля",
                "стереть",
                "выйти",
                "отписаться",
                "отменить",
                "çıkış",
                // A crawl never decides anything, even when a badly built site does it with a GET link.
                "approve",
                "reject",
                "decline",
                "одобрить",
                "утвердить",
                "отклонить",
                "reddet",
            )

        /**
         * Deciding verbs that must match as whole words: `Təsdiqlə` (approve) is unsafe, while `Təsdiqlər` (the list of
         * approvals) is a page worth exploring, and so are `Выходные` (the weekend) and `Kaldıraç` (leverage).
         */
        val UNSAFE_WORDS: Set<String> = setOf("təsdiqlə", "rədd", "imtina", "çıx", "выход", "onayla", "çık", "kaldır")

        /** Words of a button after which something is gone for good: no step of a draft may press it. */
        private val IRREVERSIBLE =
            setOf(
                "delete",
                "deletion",
                "remove",
                "removal",
                "destroy",
                "erase",
                "purge",
                "wipe",
                "terminate",
                "deactivate",
                "deactivation",
                "sil",
                "silin",
                "silmək",
                "silinmə",
                "удали",
                "удалени",
                "удаля",
                "стереть",
                "уничтож",
                "деактивир",
            )
        private val IRREVERSIBLE_PHRASES =
            listOf(
                "close account",
                "close my account",
                "close the account",
                "transfer ownership",
                "hesabı bağla",
                "hesabımı bağla",
                "закрыть аккаунт",
                "закрыть счет",
                "закрыть учетную запись",
                "передать права",
                "kaldır",
                "hesabı kapat",
                "hesabımı kapat",
                "sahipliği devret",
                // The whole site's data or the site itself, for everybody who uses it.
                "clean",
                "clear all",
                "clear data",
                "clear database",
                "clean up",
                "drop database",
                "empty database",
                "reset all",
                "reset data",
                "reset database",
                "restore database",
                "factory reset",
                "initialize",
                "initialise",
                "reinitialize",
                "shutdown",
                "shut down",
                "bazanı təmizlə",
                "bazanı sıfırla",
                "hamısını sil",
                "hamısını təmizlə",
                "очистить все",
                "очистить базу",
                "очистить данные",
                "сбросить базу",
                "сбросить все",
                "сброс настроек",
                "tümünü temizle",
                "hepsini temizle",
                "veritabanını temizle",
                "veritabanını sıfırla",
                "verileri sıfırla",
                "fabrika ayarlarına",
            )

        /** Path segments (without an extension) of the part of a site where its owner runs it. */
        private val ADMIN_SEGMENTS = setOf("admin", "administrator", "administration", "wp-admin", "backoffice", "back-office")

        /** Two-word forms such as `log out`, `sign-out`, `log_off` (the words are split at any separator). */
        private val UNSAFE_PAIRS =
            setOf("log out", "log off", "sign out", "sign off", "завершить сеанс", "iptal et", "oturumu kapat", "oturumu sonlandır")

        private val MACHINE_PREFIXES = listOf("/api/", "/test/", "/graphql")

        private val DOWNLOAD_EXTENSIONS =
            setOf(
                "pdf",
                "zip",
                "gz",
                "tgz",
                "rar",
                "7z",
                "exe",
                "dmg",
                "msi",
                "apk",
                "iso",
                "csv",
                "xls",
                "xlsx",
                "doc",
                "docx",
                "ppt",
                "pptx",
                "png",
                "jpg",
                "jpeg",
                "gif",
                "webp",
                "svg",
                "ico",
                "mp3",
                "mp4",
                "webm",
                "avi",
                "mov",
                "css",
                "js",
                "json",
                "xml",
                "txt",
                "woff",
                "woff2",
                "ttf",
            )

        /** True when the address or the visible text of a link suggests logging out or destroying data. */
        fun looksUnsafe(vararg texts: String): Boolean =
            texts.any { text ->
                Keywords.containsStem(text, UNSAFE_STEMS) ||
                    UNSAFE_WORDS.any { Keywords.containsPhrase(text, it) } ||
                    UNSAFE_PAIRS.any { Keywords.containsPhrase(text, it) }
            }

        /** True when one of [texts] (a button, its form, the address it sends to) says that it deletes or closes something. */
        fun looksIrreversible(vararg texts: String): Boolean =
            texts.any { text ->
                Keywords.containsStem(text, IRREVERSIBLE) || IRREVERSIBLE_PHRASES.any { Keywords.containsPhrase(text, it) }
            }

        /**
         * True when [urlPattern] is of the part of a site where its owner runs it (`/admin.htm`, `/shop/admin/settings`).
         * Seen by anybody without signing in, its forms change the site for everyone, so they are only looked at.
         */
        fun isAdminPage(urlPattern: String): Boolean =
            urlPattern.split('/', '#').any { it.substringBefore('.').lowercase() in ADMIN_SEGMENTS }

        private fun isMachineEndpoint(path: String): Boolean {
            val lower = path.lowercase()
            return MACHINE_PREFIXES.any { prefix -> lower == prefix.trimEnd('/') || lower.startsWith(prefix.trimEnd('/') + "/") }
        }

        private fun isDownload(path: String): Boolean {
            val last = path.substringAfterLast('/')
            if (!last.contains('.')) return false
            return last.substringAfterLast('.').lowercase() in DOWNLOAD_EXTENSIONS
        }
    }
}
