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

import az.petek.browser.domain.ObservedMutation
import az.petek.browser.domain.PageElement
import az.petek.browser.domain.UnsafeLinks

/** How buttons and fields on the way to a new thing of one's own are called ([OwnWorkMaker], [BuildCheck]). */
internal object BuildWords {
    private fun whole(words: String) = Regex("[^\\p{L}]*(?:$words)[^\\p{L}]*", RegexOption.IGNORE_CASE)

    private fun word(words: String) = Regex("(?<!\\p{L})(?:$words)(?!\\p{L})", RegexOption.IGNORE_CASE)

    private const val FEW_MORE = "(?: \\p{L}+){0,2}"

    /** Keeps the thing. */
    private val SAVES =
        whole(
            "(?:save|create|add|done|finish|yadda saxla|saxla|yarat|əlavə et|сохранить|создать|добавить|готово|" +
                "kaydet|oluştur|ekle|bitir)$FEW_MORE",
        )

    /** Leads on to the point where the thing can be kept. */
    private val LEADS_ON =
        whole(
            "visualize|run|run query|preview|next|next step|continue|növbəti|davam( et)?|далее|продолжить|ileri|devam( et)?",
        )

    /** What a thing is called by. */
    private val NAMES =
        word(
            "name|title|called|subject|ad|adı|başlıq|başlığı|название|имя|наименование|заголовок|isim|başlık|untitled|adsız|без названия",
        )

    /** Looks for things, or names somebody or something else than the new thing. */
    private val NOT_ITS_NAME =
        word("search|filter|find|jump|user ?name|host|domain|file|e-?mail|axtar|axtarış|поиск|найти|фильтр|ara|filtre")

    /** Shows all there is instead of choosing one, or leads away from the new thing. */
    private val NO_CHOICE =
        word("browse|all|more|import|upload|learn|help|docs|connect|hamısı|idxal|yüklə|все|импорт|загрузить|справка|tümü|içe aktar|yardım")

    /** Opens the menu of what can be done with the thing. */
    private val MORE =
        word("more|options|actions|menu|command menu|daha çox|seçimlər|əməliyyatlar|menyu|ещё|еще|действия|меню|daha fazla|işlemler|menü")

    private val EDITS =
        whole("(?:edit|rename|adını dəyiş|redaktə(?: et)?|редактировать|переименовать|изменить|düzenle|yeniden adlandır)(?: \\p{L}+){0,2}")

    /** What is the same for every thing of a kind, or for the whole site. */
    private val FOR_ALL =
        word("layout|settings|profile|account|fields?|görünüş|tənzimləmə\\p{L}*|макет|настройки|профиль|düzen|ayarlar\\p{L}*")
    private val DELETES =
        whole("(?:move to (?:the )?trash|trash|delete|sil|zibil qutusuna at|удалить|в корзину|çöpe taşı|çöp kutusuna taşı)$FEW_MORE")
    private val GONE =
        word(
            "trash|deleted|removed|restore|not found|no longer|doesn.?t exist|does not exist|silinib|silindi|bərpa et|tapılmadı|" +
                "удал[её]н\\p{L}*|восстановить|не найден\\p{L}*|silindi|geri yükle|bulunamadı",
        )

    private val PRESSED = setOf("button", "link", "menuitem", "option", "clickable")
    private val CHOICES = setOf("menuitem", "option")

    fun saves(element: PageElement): Boolean = element.role == "button" && SAVES.matches(element.name.trim())

    fun leadsOn(element: PageElement): Boolean = element.role == "button" && LEADS_ON.matches(element.name.trim())

    fun edits(element: PageElement): Boolean =
        element.role in PRESSED && EDITS.matches(element.name.trim()) && !FOR_ALL.containsMatchIn(element.name)

    fun deletes(element: PageElement): Boolean = element.role in PRESSED && DELETES.matches(element.name.trim())

    fun opensMenu(element: PageElement): Boolean =
        element.role == "button" && element.enabled && (MORE.containsMatchIn(element.name) || element.name.trim() in DOTS)

    /** A field for the name of the thing. */
    fun takesName(element: PageElement): Boolean =
        isText(element) && NAMES.containsMatchIn(element.name) && !NOT_ITS_NAME.containsMatchIn(element.name)

    fun isText(element: PageElement): Boolean = element.role == "textbox" && element.enabled

    /** One of several to choose from: what the new thing is made of. */
    fun isChoice(element: PageElement): Boolean =
        element.role in CHOICES && element.enabled && element.name.any(Char::isLetter) && !NO_CHOICE.containsMatchIn(element.name) &&
            !UnsafeLinks.looksUnsafe(element.name)

    /** What is made, by the button that makes it: "Company" of "Create new Company"; the button's own words when it names nothing. */
    fun thing(button: String): String = STARTS.replaceFirst(button, "").trim().ifEmpty { button }

    fun saysGone(text: String): Boolean = GONE.containsMatchIn(text)

    private val STARTS =
        Regex(
            "^[^\\p{L}]*(?:(?:create|add)(?: an?)?(?: new)?|new|yeni|создать|добавить|новый|новая|новое)(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )
    private val DOTS = setOf("…", "...", "⋮", "⋯", "•••")

    /** Whether [request] (`POST https://site.example/api/search`) only asks although it is sent like one that writes. */
    fun asks(request: String): Boolean = request.startsWith("POST ") && ASKS.containsMatchIn(request)

    /** Whether [answer] may be to a request that keeps something; an address for asking and writing alike may. */
    fun mayWrite(answer: ObservedMutation): Boolean = !asks(answer.describe())

    /** Whether the address of [answer] leaves no doubt that its request was one that keeps something. */
    fun writes(answer: ObservedMutation): Boolean = mayWrite(answer) && !BOTH.containsMatchIn(answer.path)

    private val ASKS =
        Regex("/(?:query|queries|search|dataset|recents?|views?|events?|track|analytics|telemetry|metrics|logs?|query_metadata)(?:[/? ]|$)")
    private val BOTH = Regex("/(?:graphql|metadata|rpc|trpc)(?:[/?]|$)")
}
