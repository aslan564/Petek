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

import az.petek.browser.domain.ListLink
import az.petek.browser.domain.UnsafeLinks
import az.petek.browser.domain.WordMatching

/**
 * Tells what stands beside or in a list and does something to it ("Delete", "Empty trash", `?archive=1`) from what only shows it
 * otherwise. Some sites change things by a plain link, which no hold on writing requests stops, so `list_checks` never presses one.
 */
internal object ListActs {
    /** Whole words, folded; what ends or decides something is told by [UnsafeLinks] already. */
    private val ACTS =
        (
            "edit archive unarchive cancel empty clear restore reset duplicate clone mark publish unpublish send resend pay block " +
                "unblock ban unban lock unlock vote upvote downvote " +
                "like add buy close reopen disable enable activate confirm assign unassign trash " +
                "iptal redaktə düzəlt arxivlə arxivləşdir arxivə təmizlə boşalt bərpa sıfırla göndər blokla bağla kopyala ödə " +
                "düzenle arşivle arşive temizle gönder yayınla ekle engelle kapat çoğalt öde " +
                "редактировать изменить править архивировать отмена очистить восстановить сбросить отправить опубликовать добавить " +
                "купить оплатить заблокировать закрыть копировать дублировать подтвердить"
        ).split(' ').map(WordMatching::fold).toSet()

    /** What was done to a thing already is a status to choose by: "Deleted", "Approved", "Удалённые". */
    private val DONE =
        Regex(
            "(?<!\\p{L})(?:\\p{L}+ed|silinm\\p{L}*|silinib|(?:ləğv|rədd|iptal) (?:ed|olun)\\p{L}*|reddedil\\p{L}*|onaylan\\p{L}*|" +
                "(?:удал|отклон|отмен)[её]нн\\p{L}*)(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )

    /** Keys of an address whose value names a column or a word, not a deed. */
    private val HARMLESS_KEY =
        Regex("(?:sort|order)(?:_?(?:by|dir))?|dir|direction|page|p|offset|limit|per_?page|q|search", RegexOption.IGNORE_CASE)
    private val HOST = Regex("^https?://[^/?#]*", RegexOption.IGNORE_CASE)
    private val CAMEL = Regex("(?<=\\p{Ll})(?=\\p{Lu})")

    /** Whether a control that says [label] does something. */
    fun does(label: String): Boolean = acts(DONE.replace(label, " "))

    /** Whether a control that says [label] and leads from [here] to [address] does something. */
    fun does(
        label: String,
        address: String,
        here: String,
    ): Boolean = does(label) || changesOf(address, here).any { acts(DONE.replace(it, " ")) }

    /** Whether [link] of a row, seen at [here], can be opened only to read the thing: it leads to another page and does nothing. */
    fun onlyOpens(
        link: ListLink,
        here: String,
    ): Boolean =
        ShownList.pathOf(link.address) != ShownList.pathOf(here) && link.text.any(Char::isLetterOrDigit) && !acts(link.text) &&
            changesOf(link.address, here).none(::acts)

    private fun acts(text: String): Boolean =
        UnsafeLinks.looksUnsafe(text) || WordMatching.words(text.replace(CAMEL, " ")).any { WordMatching.fold(it) in ACTS }

    /** The parts of [address] that [here] does not have: the folder or the filter one stands in says nothing about the link. */
    private fun changesOf(
        address: String,
        here: String,
    ): List<String> {
        val (path, query, fragment) = partsOf(address)
        val (herePath, hereQuery, hereFragment) = partsOf(here)
        val segments = (path.split('/') - herePath.split('/').toSet()).joinToString("/", "/")
        val asked = (query.split('&', ';') - hereQuery.split('&', ';').toSet()).filterNot { HARMLESS_KEY.matches(it.substringBefore('=')) }
        return listOf(segments) + asked + listOf(fragment).filter { it != hereFragment }
    }

    private fun partsOf(address: String): Triple<String, String, String> {
        val bare = address.replace(HOST, "")
        val before = bare.substringBefore('#')
        return Triple(before.substringBefore('?'), before.substringAfter('?', ""), bare.substringAfter('#', ""))
    }
}
