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

import az.petek.browser.domain.ListCell
import az.petek.browser.domain.ListRow
import java.math.BigDecimal

/** Whether the prices go [way] all through; equal ones may stand next to each other. */
internal fun List<BigDecimal>.follow(way: Way): Boolean =
    zipWithNext().all { (first, next) -> if (way == Way.UP) first <= next else first >= next }

/** What a sorting ("Price: low to high", "Newest", "Name A-Z", "Stock") promises: by what, and which way when it says so. */
internal data class SortWish(
    val by: By,
    val way: Way?,
    /** The words of the option, to find its column by. */
    val label: String,
    /** Whether the words themselves say it; a plain "Name" only leads people to expect A to Z. */
    val sure: Boolean = true,
) {
    enum class By { DATE, PRICE, NAME, COLUMN }

    /** What [view]'s rows show of what they are sorted by; null when that cannot be told without a guess. */
    fun column(view: ListView): List<ListCell>? {
        val columns = view.facts.columns
        // A thing may have been given a name of blanks: it stands among the others like an empty cell.
        val named = view.rows.count { it.title.isNotBlank() } * 2 > view.rows.size
        if (columns.isEmpty() && by == By.NAME) return view.rows.map { ListCell(it.title) }.takeIf { named }
        if (columns.isEmpty()) return view.rows.map { ofCard(it) ?: return null }
        val cells = columns.indices.associateWith { view.column(it) ?: return null }
        val index =
            when (by) {
                By.DATE -> {
                    // Only the day a thing came about makes it new: a due date or the day of an event says nothing about that.
                    cells.keys.singleOrNull { tellsWhen(columns[it].text) && isDates(cells.getValue(it)) }
                }

                By.PRICE -> {
                    columns.indices.singleOrNull { PRICE.containsMatchIn(columns[it].text) }
                }

                By.NAME -> {
                    columns.indices.singleOrNull { NAME.matches(columns[it].text.trim()) }
                }

                By.COLUMN -> {
                    columns.indices.singleOrNull { isIn(columns[it].text, label) }
                }
            }
        return index?.let(cells::get)
    }

    private fun isDates(cells: List<ListCell>): Boolean {
        val shown = cells.filterNot { ListValues.isBlank(it.text) && it.exact.isBlank() }
        return shown.isNotEmpty() && ListValues.dates(shown.map { it.exact.ifBlank { it.text } }).isNotEmpty()
    }

    /** Whether [words] name the moment this sorting goes by: when a thing was made or, for "recently updated", changed. */
    private fun tellsWhen(words: String): Boolean =
        !OTHER_DAY.containsMatchIn(words) && !OTHER_DAY.containsMatchIn(label) &&
            (if (CHANGED.containsMatchIn(label)) CHANGED else MADE).containsMatchIn(words)

    /** The one date of a card that says it is the wanted one. */
    private fun dateOf(row: ListRow): ListCell? {
        if (row.times.isNotEmpty()) {
            return row.times.indices
                .singleOrNull { tellsWhen(row.timeWords.getOrElse(it) { "" }) }
                ?.let { ListCell(row.times[it], row.times[it]) }
        }
        val leaves = row.leaves
        val dated =
            leaves.mapIndexedNotNull { at, leaf ->
                val before = leaves.getOrElse(at - 1) { "" }
                val words = leaf.split(' ')
                if (ListValues.dates(listOf(leaf)).isNotEmpty()) return@mapIndexedNotNull leaf.takeIf { tellsWhen(before) }
                // "Added on 3 March 2025": the date begins after a few words.
                val date = (1..minOf(MAX_BEFORE, words.size - 1)).map { words.drop(it).joinToString(" ") }
                date.firstOrNull { ListValues.dates(listOf(it)).isNotEmpty() }?.takeIf { tellsWhen(leaf) }
            }
        return dated.singleOrNull()?.let { ListCell(it) }
    }

    private fun ofCard(row: ListRow): ListCell? =
        when (by) {
            By.PRICE -> {
                MoneyTexts
                    .amounts(row.text)
                    .singleOrNull()
                    ?.value
                    ?.let { ListCell(PageTotals.plain(it)) }
            }

            By.DATE -> {
                dateOf(row)
            }

            By.NAME, By.COLUMN -> {
                null
            }
        }

    companion object {
        /** The words before a date that say what it is the date of. */
        private const val MAX_BEFORE = 4
        private val MADE =
            Regex(
                "(?<!\\p{L})(?:creat(?:ed|ion)|add(?:ed)?(?!\\p{L})|publi|regist|posted|joined|submitted|uploaded|signed up|" +
                    "yaradıl|yaranma|" +
                    "əlavə|dərc|nəşr|qeydiyyat|yerləşdiril|созда|добавл|опублик|публикац|размещ|регистрац|зарегистр|" +
                    "oluştur|eklen|yayın|kayıt)",
                RegexOption.IGNORE_CASE,
            )
        private val CHANGED =
            Regex(
                "(?<!\\p{L})(?:updat|modif|chang|edited|yenilən|dəyişdiril|обновл|измен|güncelle|değişti)",
                RegexOption.IGNORE_CASE,
            )
        private val OTHER_DAY =
            Regex(
                "(?<!\\p{L})(?:due|deadline|events?(?!\\p{L})|birth|deliver|start|end(?:s|ed)?(?!\\p{L})|expir|" +
                    "son tarix|son gün|son müddət|" +
                    "tədbir|doğum|çatdırıl|başlama|bitmə|срок|дедлайн|событи|мероприят|рожден|доставк|начал|оконча|истека|" +
                    "etkinlik|teslim|son tarih|bitiş|başlangıç)",
                RegexOption.IGNORE_CASE,
            )

        /** What says by itself that it is about the price. */
        private val CHEAP_FIRST =
            Regex(
                "(?<!least )cheap(?:est)?\\b(?! last)|(?:least|less) expensive\\b|ucuz\\p{L}*.{0,6}(?:baha|pahalı)|" +
                    "(?:əvvəl\\p{L}*|önce|ən|en) ucuz|ucuzlar əvvəl|сначала (?:дешев|недорог)|самые дешев|en düşük fiyat",
                RegexOption.IGNORE_CASE,
            )
        private val DEAR_FIRST =
            Regex(
                "(?<!least |less )expensive\\b(?! last)|(?:baha|pahalı)\\p{L}*.{0,6}ucuz|(?:əvvəl\\p{L}*|önce|ən|en) (?:baha|pahalı)|" +
                    "сначала дорог|самые дорог|en yüksek fiyat",
                RegexOption.IGNORE_CASE,
            )

        /** Which way, of whatever the label or the name of the choice is about. */
        private val LOW_FIRST =
            Regex(
                "\\blow(?:est)?\\b.{0,12}\\bhigh|\\basc(?:ending)?\\b|↑|(?<!\\p{L})artan|aşağıdan yuxarı|düşükten yükse|(?:по )?возраст",
                RegexOption.IGNORE_CASE,
            )
        private val HIGH_FIRST =
            Regex(
                "\\bhigh(?:est)?\\b.{0,12}\\blow|\\bdesc(?:ending)?\\b|↓|(?<!\\p{L})azalan|yuxarıdan aşağı|yüksekten düşü|(?:по )?убыв",
                RegexOption.IGNORE_CASE,
            )

        /** An option that names a way and nothing it is the way of. */
        private val ONLY_WAY =
            Regex(
                "low(?:est)? (?:to|-|–|→) high(?:est)?|high(?:est)? (?:to|-|–|→) low(?:est)?|asc(?:ending)?|desc(?:ending)?|↑|↓|" +
                    "artan|azalan|aşağıdan yuxarı|yuxarıdan aşağı|düşükten yükseğe|yüksekten düşüğe|по (?:возрастанию|убыванию)",
                RegexOption.IGNORE_CASE,
            )
        private val PRICE =
            Regex(
                "\\b(?:price|cost|amount)|qiymət|məbləğ|цена|цене|цены|стоимост|сумма|(?<!\\p{L})(?:fiyat|tutar)",
                RegexOption.IGNORE_CASE,
            )

        /** A number beside the price that a row may show no less than the price itself. */
        private val NOT_THE_PRICE =
            Regex(
                "\\b(?:rating|rated|review|discount|sale|drop|saving|per)|\\bunit|reytinq|endirim|рейтинг|отзыв|скидк|puan|indirim|yorum",
                RegexOption.IGNORE_CASE,
            )
        private val NAME = Regex("(?:\\p{L}+ )?(?:name|title|ad|adı|isim|başlıq|başlık|имя|название|наименование)", RegexOption.IGNORE_CASE)
        private val NEWEST =
            Regex(
                "\\b(?:newest|latest|recent(?:ly)?|f[ua]rthest (?:due )?date)\\b(?<!least recent)(?<!least recently)|" +
                    "(?<!\\p{L})ən yeni|yenilər|yenidən köhnəyə|əvvəlcə yeni|новые|недавн|(?<!\\p{L})en yeni|yeniden eskiye",
                RegexOption.IGNORE_CASE,
            )
        private val OLDEST =
            Regex(
                "\\b(?:oldest|least recent(?:ly)?|earliest|(?:closest|soonest|nearest) (?:due )?date)\\b|(?<!\\p{L})ən köhnə|" +
                    "köhnələr|köhnədən yeniyə|əvvəlcə köhnə|старые|(?<!\\p{L})en eski|eskiden yeniye",
                RegexOption.IGNORE_CASE,
            )
        private val A_TO_Z = Regex("(?<!\\p{L})[aа]\\s*(?:-|–|—|→|to|>)\\s*[zя](?!\\p{L})", RegexOption.IGNORE_CASE)
        private val Z_TO_A = Regex("(?<!\\p{L})[zя]\\s*(?:-|–|—|→|to|>)\\s*[aа](?!\\p{L})", RegexOption.IGNORE_CASE)
        private val ALPHABET = Regex("alphabetic|əlifba|алфавит", RegexOption.IGNORE_CASE)
        private val REVERSED = Regex("reversed?|tərs|əks|обратн", RegexOption.IGNORE_CASE)
        private val RISING = Regex("low(?:est)? (?:to|-|–|→) high|\\basc(?:ending)?\\b|↑|\\bartan|по возраст", RegexOption.IGNORE_CASE)
        private val FALLING =
            Regex(
                "high(?:est)? (?:to|-|–|→) low|\\bdesc(?:ending)?\\b|↓|\\bazalan|по убыв|^most (?!recent|relevant|popular)",
                RegexOption.IGNORE_CASE,
            )
        private val WORDS = Regex("\\p{L}{3,}")
        private const val STEM = 5
        private val FILLER = setOf("sort", "order", "date", "tarix", "first", "highe", "lowes", "ascen", "desce", "most")

        private fun stems(text: String): Set<String> =
            WORDS
                .findAll(text.lowercase())
                .map { it.value.take(STEM).removeSuffix("s") }
                .filter { it !in FILLER }
                .toSet()

        /**
         * Which way a sorting by price goes, by what its option says; null for any other. "Low to high" alone is one only
         * where the [list] of options is called so ("Sort by price").
         */
        fun priceWay(
            label: String,
            list: String = "",
        ): Way? {
            if (NOT_THE_PRICE.containsMatchIn(label)) return null
            one(CHEAP_FIRST.containsMatchIn(label), DEAR_FIRST.containsMatchIn(label))?.let { return it }
            val listed = PRICE.containsMatchIn(list) && !NOT_THE_PRICE.containsMatchIn(list) && ONLY_WAY.matches(label.trim())
            if (!listed && !PRICE.containsMatchIn(label)) return null
            return one(LOW_FIRST.containsMatchIn(label), HIGH_FIRST.containsMatchIn(label))
        }

        private fun one(
            up: Boolean,
            down: Boolean,
        ): Way? =
            when {
                up && !down -> Way.UP
                down && !up -> Way.DOWN
                else -> null
            }

        /** The same for [label] of a link that sorts, where a bare "Name" is the name of a sorting and nothing else. */
        fun ofLink(
            label: String,
            headings: List<String>,
        ): SortWish? =
            of(label, headings)
                ?: SortWish(By.NAME, Way.UP, label, sure = false).takeIf { NAME.matches(label.trim()) && headings.isEmpty() }

        /** Whether [label] asks for what is due next: "Earliest due date", "Closest deadline". */
        fun asksWhatIsDue(label: String): Boolean = OLDEST.containsMatchIn(label) && DUE.containsMatchIn(label)

        private val DUE = Regex("(?<!\\p{L})due(?!\\p{L})|deadline|son tarix|son tarih|müddət|срок", RegexOption.IGNORE_CASE)

        /** The words that say no more than "newest first"; what was viewed, sold or answered lately has a day of its own. */
        private val ONLY_WHEN =
            Regex(
                "newest|latest|recent|most|least|oldest|earliest|first|items?|to|by|sort(?:ed)?|order|date|" +
                    "ən|yeni|yenilər|köhnə|köhnələr|əvvəl|əvvəlcə|yenidən|köhnəyə|köhnədən|yeniyə|tarix|tarixi|tarixə|görə|sırala|" +
                    "сначала|самые|новые|старые|недавние|от|к|новых|старым|старых|новым|по|дате|дата|" +
                    "en|eski|önce|yeniden|eskiye|eskiden|yeniye|tarih|tarihi|tarihe|göre",
                RegexOption.IGNORE_CASE,
            )
        private val BARELY = Regex("recently|недавно|son|zaman|time|on|at", RegexOption.IGNORE_CASE)
        private val LETTERS = Regex("\\p{L}+")

        /** Whether [label] speaks of the day a thing was made or changed, or of no particular one, and of nothing else. */
        private fun saysOnlyWhen(label: String): Boolean {
            val words = LETTERS.findAll(label).map { it.value }.toList()
            val told = words.filter { MADE.matchesAt(it, 0) || CHANGED.matchesAt(it, 0) }
            return (words - told.toSet()).all { ONLY_WHEN.matches(it) || (told.isNotEmpty() && BARELY.matches(it)) }
        }

        /** "A-Z" alone goes by the name; "Brand A-Z" by the brand, which only a column of that name shows. */
        private fun byLetters(
            label: String,
            way: Way,
            headings: List<String>,
        ): SortWish? {
            val bare = listOf(A_TO_Z, Z_TO_A, REVERSED).fold(label) { text, said -> text.replace(said, " ") }
            val about = LETTERS.findAll(bare).map { it.value }.toList()
            // "Brand name A-Z" is about the brand: a column called "Name" alone does not show it.
            val other = about.filterNot { BY_NAME.matches(it) }.joinToString(" ")
            return when {
                other.isEmpty() -> SortWish(By.NAME, way, label)
                headings.count { isIn(it, other) } == 1 -> SortWish(By.COLUMN, way, other)
                else -> null
            }
        }

        private val BY_NAME =
            Regex(
                "name|names|title|titles|alphabet\\p{L}*|sort(?:ed)?|order(?:ed)?|by|from|to|the|in|asc(?:ending)?|desc(?:ending)?|" +
                    "ad|adı|adına|ada|başlıq|başlığa|əlifba|sırala|sıra|sırası|sırasına|görə|üzrə|ilə|artan|azalan|" +
                    "по|от|до|имя|имени|название|названию|наименованию|алфавит\\p{L}*|" +
                    "isim|isme|ismine|başlık|başlığa|alfabetik|göre",
                RegexOption.IGNORE_CASE,
            )

        /** Whether [label] says every word of [heading]. */
        private fun isIn(
            heading: String,
            label: String,
        ): Boolean = stems(heading).let { it.isNotEmpty() && stems(label).containsAll(it) }

        /** What the option [label] promises of a list with [headings]; null when it is no sorting that can be judged. */
        fun of(
            label: String,
            headings: List<String> = emptyList(),
        ): SortWish? {
            val price = priceWay(label)
            val time = one(OLDEST.containsMatchIn(label), NEWEST.containsMatchIn(label))
            val alphabet =
                one(A_TO_Z.containsMatchIn(label), Z_TO_A.containsMatchIn(label))
                    ?: (if (REVERSED.containsMatchIn(label)) Way.DOWN else Way.UP).takeIf { ALPHABET.containsMatchIn(label) }
            val way = one(RISING.containsMatchIn(label), FALLING.containsMatchIn(label))
            val heading = headings.count { isIn(it, label) } == 1
            return when {
                time != null -> SortWish(By.DATE, time, label).takeIf { saysOnlyWhen(label) }
                alphabet != null -> byLetters(label, alphabet, headings)
                price != null -> SortWish(By.PRICE, price, label)
                way != null && heading -> SortWish(By.COLUMN, way, label)
                heading && stems(label).size <= 2 -> SortWish(By.COLUMN, null, label)
                else -> null
            }
        }
    }
}
