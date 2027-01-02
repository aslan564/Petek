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
import az.petek.browser.domain.OrdersByBody
import az.petek.browser.domain.PageElement
import az.petek.browser.domain.UnsafeLinks
import az.petek.browser.domain.VisitCounters

/** How buttons and fields on the way to a new thing of one's own are called ([OwnWorkMaker], [BuildCheck]). */
internal object BuildWords {
    private fun whole(words: String) = Regex("[^\\p{L}]*(?:$words)[^\\p{L}]*", RegexOption.IGNORE_CASE)

    fun word(words: String) = Regex("(?<!\\p{L})(?:$words)(?!\\p{L})", RegexOption.IGNORE_CASE)

    private const val FEW_MORE = "(?: \\p{L}+){0,2}"

    /** "Lövhəni sil", "Panoyu kaydet": the word for what is done stands last in some languages. */
    private const val FEW_BEFORE = "(?:\\p{L}+ ){0,2}"

    /** Keeps the thing. */
    private val SAVES =
        whole(
            "(?:save|create|add|done|finish|update|apply|ok|сохранить|создать|добавить|готово|обновить|применить)$FEW_MORE|" +
                "$FEW_BEFORE(?:yadda saxla|saxla|yarat|əlavə et|yenilə|tətbiq et|bitir|kaydet|oluştur|ekle|güncelle|uygula)",
        )

    private val KEEPS =
        whole("save|create|add|сохранить|создать|добавить|yadda saxla|saxla|yarat|əlavə et|kaydet|oluştur|ekle")

    /** Leads on to the point where the thing can be kept. */
    private val LEADS_ON =
        whole(
            "visualize|preview|next|next step|continue|növbəti|davam( et)?|далее|продолжить|ileri|devam( et)?",
        )

    /** What a thing is called by. */
    private val NAMES =
        word(
            "name|title|called|subject|ad|adı|başlıq|başlığı|название|имя|наименование|заголовок|isim|başlık|untitled|adsız|без названия",
        )

    /** Looks for things, or names somebody or something else than the new thing. */
    private val NOT_ITS_NAME =
        word("search|filter|find|jump|select|table|column|user ?name|host|domain|file|e-?mail|axtar|axtarış|поиск|найти|фильтр|ara|filtre")

    private val LOOKS_FOR = word("search|filter|find|jump|axtar|axtarış|поиск|найти|фильтр|ara|filtre")

    /** Shows all there is instead of choosing one, or leads away from the new thing. */
    private val NO_CHOICE =
        word("browse|all|more|import|upload|learn|help|docs|connect|hamısı|idxal|yüklə|все|импорт|загрузить|справка|tümü|içe aktar|yardım")

    /** Opens the menu of what can be done with the thing. */
    private val MORE =
        whole(
            "(?:(?:open|show|view) )?(?:(?:more|other) )?(?:options|actions|menu)|more|command menu|" +
                ".{1,40}(?:and|və|и|ve) (?:more|digər|ещё|diğer)|" +
                "daha çox|(?:digər |daha çox )?(?:seçimlər|əməliyyatlar)|menyu|ещё|еще|(?:другие )?действия|меню|" +
                "daha fazla|(?:diğer )?(?:işlemler|seçenekler)|menü",
        )

    private val EDITS =
        whole(
            "(?:edit|rename|modify|change name|редактировать|переименовать|изменить|правка)$FEW_MORE|" +
                "$FEW_BEFORE(?:adını dəyiş(?:dir)?|redaktə(?: et)?|düzəliş(?: et)?|düzəlt|düzenle|yeniden adlandır|adını değiştir)",
        )

    /** What is the same for every thing of a kind, or for the whole site. */
    private val FOR_ALL =
        word("layout|settings|profile|account|fields?|görünüş|tənzimləmə\\p{L}*|макет|настройки|профиль|düzen|ayarlar\\p{L}*")
    private val DELETES =
        whole(
            "(?:move to (?:the )?(?:trash|bin)|trash|delete|remove|удалить|убрать|в корзину|переместить в корзину)$FEW_MORE|" +
                "$FEW_BEFORE(?:sil|zibil qutusuna at|çöpe taşı|çöp kutusuna taşı|kaldır)",
        )
    private val GONE =
        word(
            "trash(?:ed)?|bin|archived|deletion|deleted|removed|" +
                "restore|recover|undelete|undo|put back|not found|no longer|doesn.?t exist|does not exist|" +
                "silinib|silindi|silinmiş\\p{L}*|silin[əe]c[əe]k\\p{L}*|zibil\\p{L}*|arxiv\\p{L}*|bərpa(?: et)?|geri qaytar|tapılmadı|" +
                "удал[её]н\\p{L}*|корзин\\p{L}*|архив\\p{L}*|восстановить|вернуть|не найден\\p{L}*|" +
                "çöp\\p{L}*|arşiv\\p{L}*|geri (?:yükle|al)|bulunamadı",
        )

    /** Does more with a thing than keep it. */
    private val DOES_MORE =
        word(
            "launch|start|run|submit|order|go live|activate|deploy|execute|schedule|share|post|send|notify|invite|publish|" +
                "başlat|işə sal|göndər|sifariş\\p{L}*|paylaş|dərc et\\p{L}*|yayımla|запустить|начать|отправить|поделиться|опубликовать|çalıştır|gönder|yayına al",
        )

    /** Whom a list to choose from is about. */
    private val SOMEBODY =
        word(
            "customers?|clients?|requesters?|patients?|students?|employees?|teams?|müştəri\\p{L}*|xəstə\\p{L}*|tələbə\\p{L}*|" +
                "komanda\\p{L}*|клиент\\p{L}*|пациент\\p{L}*|студент\\p{L}*|команд\\p{L}*|müşteri\\p{L}*|hasta\\p{L}*|öğrenci\\p{L}*|" +
                "contacts?|friends?|colleagues?|teammates?|əlaqə\\p{L}*|kontakt\\p{L}*|dost\\p{L}*|həmkar\\p{L}*|" +
                "контакт\\p{L}*|друз\\p{L}*|коллег\\p{L}*|kişi\\p{L}*|arkadaş\\p{L}*|" +
                "assign\\p{L}*|owner|members?|people|users?|person|recipients?|guests?|attendees?|participants?|" +
                "reviewers?|collaborators?|" +
                "məsul\\p{L}*|sahib\\p{L}*|üzv\\p{L}*|istifadəçi\\p{L}*|исполнител\\p{L}*|владелец|участник\\p{L}*|пользовател\\p{L}*|" +
                "atanan\\p{L}*|üye\\p{L}*|kullanıcı\\p{L}*",
        )

    /** What a list to choose from has to be about by its heading, as nothing holds back what choosing somebody does. */
    private val SOURCES =
        word(
            "data|datasets?|tables?|templates?|types?|kinds?|sources?|models?|formats?|charts?|layouts?|" +
                "məlumat\\p{L}*|cədvəl\\p{L}*|şablon\\p{L}*|" +
                "növ\\p{L}*|mənbə\\p{L}*|данны\\p{L}*|таблиц\\p{L}*|шаблон\\p{L}*|тип\\p{L}*|вид|источник\\p{L}*|" +
                "veri\\p{L}*|tablo\\p{L}*|tür\\p{L}*|kaynak\\p{L}*",
        )

    private val NO_NAME = word("untitled|unnamed|no name|adsız|без названия|isimsiz|başlıqsız|başlıksız")
    private val PRESSED = setOf("button", "link", "menuitem", "option", "clickable")

    /** A link is a question to the server, which nothing holds back: one that deletes would do so while it is only tried. */
    private val DELETERS = setOf("button", "menuitem")
    private val CHOICES = setOf("menuitem", "option")

    /** Keeps the thing and does nothing more with it: "Save and share" is not one. */
    fun saves(element: PageElement): Boolean =
        element.role == "button" && SAVES.matches(element.name.trim()) && !DOES_MORE.containsMatchIn(element.name)

    /** Says that it keeps the new thing and names nothing: "Done" or "Update Acme" may stand beside what others have. */
    fun keepsIt(button: String): Boolean = KEEPS.matches(button.trim())

    fun leadsOn(element: PageElement): Boolean = element.role == "button" && LEADS_ON.matches(element.name.trim())

    fun edits(element: PageElement): Boolean =
        element.role in PRESSED && EDITS.matches(element.name.trim()) && !FOR_ALL.containsMatchIn(element.name)

    /** Deletes one thing, and by its words nothing wider ("Delete project", "Delete 3 items"). */
    fun deletes(element: PageElement): Boolean =
        element.role in DELETERS && DELETES.matches(element.name.trim()) && Confirmation.isNarrow(element.name)

    fun doesMore(element: PageElement): Boolean = element.role == "button" && doesMore(element.name)

    fun doesMore(button: String): Boolean = DOES_MORE.containsMatchIn(button)

    /** Asks for a person to be chosen or named, by what it is called. */
    fun asksForSomebody(element: PageElement): Boolean =
        element.role in setOf("textbox", "combobox", "searchbox", "listbox") && SOMEBODY.containsMatchIn(element.name)

    /** Whether the heading over [option] says that it is something a thing is made from: whatever else is listed may be somebody. */
    fun isSource(option: PageElement): Boolean =
        option.section.orEmpty().let { SOURCES.containsMatchIn(it) && !SOMEBODY.containsMatchIn(it) }

    fun opensMenu(element: PageElement): Boolean =
        element.role == "button" && element.enabled && (MORE.matches(element.name.trim()) || element.name.trim() in DOTS)

    /** A field for the name of the thing. */
    fun takesName(element: PageElement): Boolean =
        isText(element) && NAMES.containsMatchIn(element.name) && !NOT_ITS_NAME.containsMatchIn(element.name)

    /** A field to look for things with. */
    fun looksFor(element: PageElement): Boolean = LOOKS_FOR.containsMatchIn(element.name)

    fun isText(element: PageElement): Boolean = element.role == "textbox" && element.enabled

    /** A box for a text or for a number. */
    fun takesText(element: PageElement): Boolean = isText(element) || (element.role == "spinbutton" && element.enabled)

    fun namesSomebody(words: String): Boolean = SOMEBODY.containsMatchIn(words)

    /** What sites show in place of a name that is not there. */
    fun isNoName(words: String): Boolean = NO_NAME.containsMatchIn(words)

    /** One of several to choose from: what the new thing is made of. */
    fun isChoice(element: PageElement): Boolean =
        element.role in CHOICES && element.enabled && element.name.any(Char::isLetter) && !NO_CHOICE.containsMatchIn(element.name) &&
            !UnsafeLinks.looksUnsafe(element.name)

    /** What is made, by the button that makes it: "Company" of "Create new Company"; the button's own words when it names nothing. */
    fun thing(button: String): String = ENDS.replace(STARTS.replaceFirst(button, ""), "").trim().ifEmpty { button }

    /** The words of [text] that say something is gone or in a bin; a menu may hold some at all times, so they are compared. */
    fun goneIn(text: String): Map<String, Int> =
        GONE
            .findAll(text)
            .map { it.value.lowercase() }
            .groupingBy { it }
            .eachCount()

    private val STARTS =
        Regex(
            "^[^\\p{L}]*(?:(?:create|add)(?: an?)?(?: new)?|new|yeni|создать|добавить|новый|новая|новое)(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )
    private val ENDS = Regex(" (?:yarat|əlavə et|oluştur|ekle)[^\\p{L}]*$", RegexOption.IGNORE_CASE)
    private val DOTS = setOf("…", "...", "⋮", "⋯", "•••")

    /** Whether [request] (`POST https://site.example/api/search`) only asks although it is sent like one that writes. */
    fun asks(request: String): Boolean =
        request.startsWith("POST ") &&
            request.substringAfter(' ').substringBefore('?').let { ASKS.containsMatchIn(it) || VisitCounters.covers(it) }

    /** Whether [answer] is to an address that takes all orders, whatever they are. */
    fun takesAllOrders(answer: ObservedMutation): Boolean = OrdersByBody.takesAll(answer.path)

    /**
     * Whether [answer] may be to a request that keeps something; an address for asking and writing alike may. [about] is the kind of thing
     * that is worked on: where that is an event, `/api/events` counts no visits.
     */
    fun mayWrite(
        answer: ObservedMutation,
        about: String = "",
    ): Boolean {
        val address = "${answer.origin ?: OWN}${answer.path}"
        return !asks("${answer.method} $address") && !VisitCounters.probablyCovers(address, "$OWN/${about.lowercase().replace(' ', '-')}")
    }

    /** Only as the last word of an address: `/api/search/7/delete` is an order. */
    private val ASKS = Regex("/(?:query|search|heartbeat|presence|ping)/?$", RegexOption.IGNORE_CASE)
    private const val OWN = "https://site"
}
