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

import az.petek.browser.domain.ListFacts
import az.petek.browser.domain.ListLink
import az.petek.browser.domain.ListRow
import az.petek.browser.domain.ListWay
import az.petek.browser.domain.UnsafeLinks
import az.petek.browser.domain.WordMatching
import java.net.URLDecoder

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

    /**
     * Verbs that are a choice in a filter ("Done") and a deed in the address of a row (`/tasks/5/done`) or on the button of a form.
     */
    private val ROW_ACTS =
        (
            "complete finish done undo update save restart reboot start stop run execute pause resume hide unhide follow unfollow " +
                "refund charge toggle mute unmute pin unpin star unstar favorite subscribe join leave retry renew expire claim redeem " +
                "withdraw impersonate del rm " +
                "tamamla bitir dayandır durdur başlat yenilə gizlət izlə saxla qaytar güncelle gizle kaydet " +
                "завершить закончить остановить запустить обновить скрыть подписаться вернуть сохранить"
        ).split(' ').map(WordMatching::fold).toSet()

    /** What a link that only opens a row is called. */
    private val VIEW =
        (
            "view open details detail show see bax aç açın ətraflı открыть просмотр просмотреть посмотреть подробнее детали " +
                "görüntüle göster detay detaylar detayları incele"
        ).split(' ').map(WordMatching::fold).toSet()

    private val NOUNS =
        setOf("product", "item", "article", "page", "blog", "news", "catalog", "catalogue", "shop", "app", "admin", "ru", "az", "en", "tr")
    private val PLURAL = Regex("[a-z-]{3,}(?<![sui])s|[a-zəğçöüşı-]{2,}l[aə]r|[a-zğçöüşı-]{2,}ler")

    /** What may stand behind the id of a thing in the address of its page. */
    private val VIEW_PART = setOf("view", "show", "detail", "details", "info")
    private val ID_KEY = Regex("(?:\\w*[_-])?(?:id|uuid|slug|code|key|no|number)|\\p{Ll}+Id", RegexOption.IGNORE_CASE)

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

    /** Keys whose value is an order whatever it says: `?do=7`. */
    private val ORDERS = setOf("do", "action", "cmd", "command", "op", "operation", "task", "exec")
    private val STATUS_KEY = Regex("state|status|filter|type|is|view|show", RegexOption.IGNORE_CASE)

    /** Keys of an address that say where in a list one stands and how much of it is shown; `list-facts.js` leaves out the same. */
    val PAGING =
        Regex(
            "paged?|p|pg|page[_-]?(?:no|num|number|index|size)|page\\[\\w+]|offset|start|skip|take|cursor|after|before|per[_-]?page|limit",
            RegexOption.IGNORE_CASE,
        )

    /** Keys that mostly change how a page looks or what it does; now and then one is a choice of its own: `?size=large`, `?tab=failed`. */
    val LOOKS =
        Regex(
            "lang|language|locale|hl|theme|view|layout|format|display|style|export|download|print|action|do|cmd|op|method|token|size|tab",
            RegexOption.IGNORE_CASE,
        )

    /** Words of the keys by which lists are filtered, whatever language the page speaks: `?statusId=3`. */
    private val SIFTING =
        (
            "status statuses state states filter filters category categories type types priority assignee owner author role label labels " +
                "tag tags brand color colour country city department"
        ).split(' ').toSet()

    /** Words of the keys that sort, group or lay out, whatever else they say: `?sort_by=status`, `?viewType=list`. */
    private val ORDERING = "sort sorting order ordering dir direction by group view layout scheme".split(' ').toSet()

    /** `page=2` turns a page, `page=delete` opens one. */
    private val PAGE_KEY = Regex("page|p|offset|limit|per_?page", RegexOption.IGNORE_CASE)
    private val HOST = Regex("^https?://[^/?#]*", RegexOption.IGNORE_CASE)
    private const val MAX_LED = 2
    private val LED_TO = Regex("^(?:https?:/)?/", RegexOption.IGNORE_CASE)
    private val CAMEL = Regex("(?<=\\p{Ll})(?=\\p{Lu})")

    /** [text] of an address as it was before it was written there: `In%20progress` is "In progress". */
    fun decoded(text: String): String = runCatching { URLDecoder.decode(text, Charsets.UTF_8) }.getOrDefault(text)

    /** The words of a [key] of an address, or of a name: `statusId` is "status" and "id". */
    fun keyWords(key: String): Set<String> = foldedWords(key.replace(CAMEL, " ").replace('_', ' ')).toSet()

    /** Whether a key of these [words] may filter a list, going by what it does not say. */
    fun maySift(words: Set<String>): Boolean = words.none(ORDERING::contains)

    /** Whether [key] says that it filters a list. */
    fun sifts(key: String): Boolean = keyWords(key).let { maySift(it) && it.any(SIFTING::contains) }

    /** Whether a control that says [label] does something. */
    fun does(label: String): Boolean = acts(DONE.replace(label, " "))

    /** Whether a control that says [label] and leads from [here] to [address] does something. */
    fun does(
        label: String,
        address: String,
        here: String,
    ): Boolean = does(label) || changesOf(address, here).any { acts(DONE.replace(it, " ")) }

    /** [facts] of the list at [here] without the links beside it that do something. */
    fun without(
        facts: ListFacts,
        here: String,
    ): ListFacts {
        fun List<ListWay>.shows() = filterNot { does(it.label, it.address, here) || actsByKey(it.address, here) }
        // A link in a row is a deed on its thing as easily as a filter: "Star", `?done=3`.
        val chips =
            facts.chips.shows().filterNot { chip ->
                !isStatus(chip.address, here) && foldedWords(chip.label).any { it in ROW_ACTS }
            }
        return facts.copy(ways = facts.ways.shows(), chips = chips)
    }

    /** Whether [address], reached from [here], asks for a deed rather than for another look at the list: `?toggle=7`, `?sort=name&archive=1`. */
    fun leadsToDeed(
        address: String,
        here: String,
    ): Boolean = does("", address, here) || actsByKey(address, here)

    /**
     * Whether a page at [address], opened from the page at [here], may do something by only being asked for. Stricter than
     * [leadsToDeed], for an address nobody has judged yet: where an unknown word stands before or behind the id of a thing
     * (`/jobs/trigger/7`, `/tasks/5/complete`), it may be a verb.
     */
    fun asksForDeed(
        address: String,
        here: String,
    ): Boolean = asksForDeed(address, here, MAX_LED)

    private fun asksForDeed(
        address: String,
        here: String,
        further: Int,
    ): Boolean {
        // Nobody links through so many pages; it is not opened.
        if (further < 0) return true
        val (path, query, _) = partsOf(address)
        val (herePath, hereQuery, _) = partsOf(here)
        val folders = path.split('/').filter { it.isNotEmpty() }
        val asked = (query.split('&', ';') - hereQuery.split('&', ';').toSet()).filter { it.isNotEmpty() }
        return pathAsks(folders, herePath.split('/').filter { it.isNotEmpty() }) || asked.any(::queryAsks) ||
            // `/tasks/promote?id=5` names the thing behind the word, `/r?to=/tasks/5/complete` the page it leads on to.
            (path != herePath && folders.lastOrNull()?.let(::isNoun) == false && asked.any { ID_KEY.matches(it.substringBefore('=')) }) ||
            asked.any { part ->
                part.substringAfter('=', "").let(::unescaped).let {
                    LED_TO.containsMatchIn(it) &&
                        asksForDeed(it, here, further - 1)
                }
            }
    }

    private fun unescaped(value: String): String = value.replace("%2F", "/", true).replace("%3A", ":", true).replace("%3F", "?", true)

    private fun pathAsks(
        parts: List<String>,
        here: List<String>,
    ): Boolean {
        if (parts == here) return false
        val shared = parts.zip(here).takeWhile { (one, other) -> one == other }.size
        val rest = parts.drop(shared)
        if (rest.any { part -> acts(part) || foldedWords(part.replace(CAMEL, " ")).any { it in ROW_ACTS } }) return true
        return rest.indices.any { at ->
            val isId = rest[at].any(Char::isDigit)
            val before = if (at == 0) parts.getOrNull(shared - 1) else rest[at - 1]
            val behind = rest.getOrNull(at + 1)
            isId && listOfNotNull(before, behind).any { word -> word.none(Char::isDigit) && !isNoun(word) }
        } || (rest.size == 1 && here.lastOrNull()?.any(Char::isDigit) == true && shared == here.size && !isNoun(rest.single()))
    }

    private fun queryAsks(asked: String): Boolean {
        if (isHarmless(asked)) return false
        val key = asked.substringBefore('=').replace(CAMEL, " ")
        val value = foldedWords(asked.substringAfter('=', ""))
        return acts(DONE.replace(asked, " ")) || foldedWords(key).any { it in ROW_ACTS || it in ORDERS } ||
            (!STATUS_KEY.matches(asked.substringBefore('=')) && value.isNotEmpty() && value.all { it in ROW_ACTS })
    }

    /** `?complete=12` does it, `?state=complete` only asks for those that are. */
    private fun actsByKey(
        address: String,
        here: String,
    ): Boolean =
        changesOf(address, here).drop(1).any { part ->
            part.split('&').any { asked -> foldedWords(asked.substringBefore('=').replace(CAMEL, " ")).any { it in ROW_ACTS } }
        }

    private fun isStatus(
        address: String,
        here: String,
    ): Boolean = changesOf(address, here).drop(1).any { STATUS_KEY.matches(it.substringBefore('=')) }

    /** Whether the button that sends a form and says [label] may do more than show the list otherwise. */
    fun sends(label: String): Boolean = does(label) || foldedWords(label).any { it in ROW_ACTS }

    /**
     * The first of [rows], seen at [here], with a link that is known to only open its thing: it leads to a page of the thing and is
     * either what the row is called or says "View". A row whose links might do something is left alone.
     */
    fun opening(
        rows: List<ListRow>,
        here: String,
    ): Pair<ListRow, ListLink>? {
        val names = rows.map { nameOf(it) }
        return rows.withIndex().firstNotNullOfOrNull { (at, row) ->
            // What several rows begin with is a button or a status, not a name.
            val name = names[at].takeIf { said -> names.count { it == said } == 1 }.orEmpty()
            row.links.firstOrNull { onlyOpens(it, name, here) }?.let { row to it }
        }
    }

    private fun nameOf(row: ListRow): List<String> =
        foldedWords(row.leaves.firstOrNull() ?: row.cells.firstOrNull { it.text.isNotBlank() }?.text ?: row.text.lines().first())

    private fun onlyOpens(
        link: ListLink,
        name: List<String>,
        here: String,
    ): Boolean {
        val said = foldedWords(link.text)
        val named = name.isNotEmpty() && said.take(name.size) == name
        if (said.isEmpty() || !(named || said.any { it in VIEW }) || !said.all { it in VIEW || it in name }) return false
        // Where the first thing in a row is its button ("Done", "Undo"), the button is what the row seems to be called.
        return ShownList.pathOf(link.address) != ShownList.pathOf(here) && !acts(link.text) && said.none { it in ROW_ACTS } &&
            changesOf(link.address, here).none { part -> acts(part) || foldedWords(part.replace(CAMEL, " ")).any { it in ROW_ACTS } } &&
            isPageOfOne(link.address, said, here)
    }

    /** Whether [address] ends in the id of a thing, or in a name of it that shares a word with what the link [said]. */
    private fun isPageOfOne(
        address: String,
        said: List<String>,
        here: String,
    ): Boolean {
        val (path, query, fragment) = partsOf(address)
        val parts = (path.split('/') + fragment.substringBefore('?').split('/')).filter { it.isNotEmpty() }
        val asked = (query.split('&', ';') - partsOf(here).second.split('&', ';').toSet()).filter { it.isNotEmpty() }
        if (asked.any { !ID_KEY.matches(it.substringBefore('=')) }) return false
        val id = parts.indexOfLast { part -> part.any(Char::isDigit) }
        val named =
            parts
                .lastOrNull()
                ?.let { foldedWords(it) }
                .orEmpty()
                .any { it in said && it !in VIEW }
        val folders =
            when {
                id >= 0 && parts.drop(id + 1).all { it.lowercase() in VIEW_PART } -> parts.take(id)

                // The name of a thing in its address needs no id; beside one, the last part is a folder or a deed.
                named && id < 0 && asked.isEmpty() -> parts.dropLast(1)

                asked.isNotEmpty() && id < 0 -> parts

                else -> return false
            }
        val (herePath, _, hereFragment) = partsOf(here)
        val known = (herePath.split('/') + hereFragment.substringBefore('?').split('/')).map(::plainNoun).toSet()
        return folders.all { folder -> plainNoun(folder) in known || isNoun(folder) }
    }

    /** `/tickets/7` and `/ticket/7` are pages of the list at `/tickets`. */
    private fun plainNoun(folder: String): String = folder.substringBeforeLast('.').lowercase().removeSuffix("s")

    /**
     * Whether [folder] of an address is known to name things and not a deed: in `/jobs/trigger/7` and `/people/promote/7` the word
     * before the id does something, and no list names every such verb. The plural of a noun is no verb.
     */
    private fun isNoun(folder: String): Boolean =
        folder.substringBeforeLast('.').lowercase().let { it in NOUNS || PLURAL.matches(it) || it in VIEW_PART }

    private fun foldedWords(text: String): List<String> = WordMatching.words(text).map(WordMatching::fold)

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
        val asked = (query.split('&', ';') - hereQuery.split('&', ';').toSet()).filterNot { isHarmless(it) }
        return listOf(segments) + asked + listOf(fragment).filter { it != hereFragment }
    }

    private fun isHarmless(asked: String): Boolean {
        val key = asked.substringBefore('=')
        return HARMLESS_KEY.matches(key) && (!PAGE_KEY.matches(key) || asked.substringAfter('=', "").all(Char::isDigit))
    }

    private fun partsOf(address: String): Triple<String, String, String> {
        val bare = address.replace(HOST, "")
        val before = bare.substringBefore('#')
        return Triple(before.substringBefore('?'), before.substringAfter('?', ""), bare.substringAfter('#', ""))
    }
}
