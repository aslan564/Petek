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

/** Tells the links that end, destroy or decide something, for everything that opens a link only to read what is behind it. */
object UnsafeLinks {
    /**
     * Words that mark a destructive, session-ending or deciding link. Stems of five or more letters also match
     * longer words (`deleted`, `logoutAll`); shorter ones must be whole words (`sil`, `drop`). Words are compared
     * [WordMatching.fold]ed, so `ÇIXIŞ` and `cixis` are `çıxış`.
     */
    val UNSAFE_STEMS: Set<String> =
        setOf(
            "logout",
            "logoff",
            "signout",
            "drop",
            "unsubscribe",
            "deactivate",
            "revoke",
            "terminate",
            "wipe",
            "truncate",
            "çıxış",
            "ləğv",
            "выйти",
            "отписаться",
            "отменить",
            "çıkış",
            "çıxmaq",
            "vyhod",
            "аннулиров",
            // A crawl never decides anything, even when a badly built site does it with a GET link.
            "approve",
            "reject",
            "decline",
            "одобрить",
            "утвердить",
            "отклонить",
            "reddet",
        ) + EndingWords.DELETES

    /**
     * Deciding verbs that must match as whole words: `Təsdiqlə` (approve) is unsafe, while `Təsdiqlər` (the list of
     * approvals) is a page worth exploring, and so are `Выходные` (the weekend) and `Kaldıraç` (leverage).
     */
    val UNSAFE_WORDS: Set<String> =
        setOf("təsdiqlə", "təsdiqləyin", "təsdiq et", "təsdiq edin", "rədd", "imtina", "çıx", "accept") +
            setOf("выход", "принять", "onayla", "onaylayın", "kabul et", "kabul edin", "reddedin", "çık")

    /** "İptal" alone cancels what the page is about; in "İptal ve iade koşulları" it is a page to read. */
    private const val CANCEL = "iptal"

    /** Two-word forms such as `log out`, `sign-out`, `log_off` (the words are split at any separator). */
    private val UNSAFE_PAIRS =
        setOf("log out", "log off", "sign out", "sign off", "iptal et", "iptal edin", "iptal etmek")

    /** True when the address or the visible text of a link suggests logging out or destroying data. */
    fun looksUnsafe(vararg texts: String): Boolean =
        texts.any { text ->
            WordMatching.containsStem(text, UNSAFE_STEMS) ||
                UNSAFE_WORDS.any { WordMatching.containsPhrase(text, it) } ||
                UNSAFE_PAIRS.any { WordMatching.containsPhrase(text, it) } ||
                EndingWords.cancels(text) || EndingWords.endsAccount(text) ||
                text.split('/', ' ').filter { it.isNotEmpty() }.let { parts ->
                    // The whole text of a link, or a whole part of its address.
                    ('/' in text || parts.size == 1) && parts.any { WordMatching.fold(it) == CANCEL }
                }
        }
}
