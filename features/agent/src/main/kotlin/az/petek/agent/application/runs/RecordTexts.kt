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

import java.util.Locale

/**
 * A text `record_checks` types into one field. It begins and ends with words nothing else on the site has, so code finds it
 * on any page and tells where it was cut or changed.
 */
internal data class RecordText(
    val code: String,
    val whole: String,
) {
    /** What it begins with: enough to find it by. */
    val first: String get() = if (whole.startsWith(OwnTexts.WORD_MARK)) "${OwnTexts.WORD_MARK}$code" else "${OwnTexts.MARK} $code"
    val last: String get() = endOf(code)

    /** The words that stand between tags in it. */
    val emphasised: String get() = "q$code"
    val hasTags: Boolean get() = "<b>" in whole

    companion object {
        private const val LETTERS = "bcdfghjklmnpqrstvwxz"
        private const val CODE_LENGTH = 8

        fun endOf(code: String): String = "z$code"

        /** A code of consonants alone: no word of a language, and nothing a check for numbers would read. */
        fun code(seed: Long): String {
            var rest = seed
            return buildString {
                repeat(CODE_LENGTH) {
                    append(LETTERS[(rest % LETTERS.length).toInt()])
                    rest /= LETTERS.length
                }
            }
        }

        /** Nothing but letters and blanks: what a site that is strict about names takes too. */
        fun plain(
            code: String,
            word: String = "qeyd",
        ) = RecordText(code, "${OwnTexts.MARK} $code $word ${endOf(code)}")

        /** One word of small letters: what a tag, a branch or a short address takes. */
        fun word(code: String) = RecordText(code, "${OwnTexts.WORD_MARK}$code-${endOf(code)}")

        /** A name with a bracket nobody closed: a pattern for a site that reads one in it, plain text for any other. */
        fun bracket(
            code: String,
            isWord: Boolean,
        ) = RecordText(code, if (isWord) "${OwnTexts.WORD_MARK}$code[a-" else "${OwnTexts.MARK} $code [a- ${endOf(code)}")

        /** A name with all that breaks addresses and pages, as much of it as [most] characters hold (0: no limit). */
        fun awkward(
            code: String,
            most: Int = 0,
        ): RecordText {
            val parts = listOf("50% a/b", ".. #1 ?x", "& \"iki\"", "<b>q$code</b>", "ƏĞİı", "😀")
            val room = if (most > 0) most else Int.MAX_VALUE
            var name = "${OwnTexts.MARK} $code"
            for (part in parts) if ("$name $part ${endOf(code)}".length <= room) name += " $part"
            return RecordText(code, "$name ${endOf(code)}")
        }

        /** Three lines with a lone `<`, quotes and letters of several alphabets. */
        fun lines(code: String) =
            RecordText(code, "${OwnTexts.MARK} $code birinci & \"iki\"\n5 < 6 və 50% a/b\nüçüncü ƏĞİı 😀 ${endOf(code)}")

        /** A name whose last word has no place to break, [length] characters in all. */
        fun oneWord(
            code: String,
            length: Int,
        ) = RecordText(code, "${OwnTexts.MARK} $code".padEnd(length, 'W'))

        /** [length] characters of words. */
        fun long(
            code: String,
            length: Int,
        ): RecordText {
            val end = " ${endOf(code)}"
            val start = "${OwnTexts.MARK} $code"
            val room = length - end.length
            return RecordText(code, (start + " uzun mətn".repeat(length)).take(room).trimEnd().padEnd(room, 'n') + end)
        }
    }
}

/** What a page did with a [RecordText]. */
internal enum class TextFault(
    val words: String,
) {
    /** `&amp;` where `&` was typed: the text was made safe for a page twice. */
    ESCAPED("shows it with its characters written as codes"),
    CUT("shows only the beginning of it, without a sign that there is more"),
    LETTERS("lost letters or signs of it"),
    TAGS_GONE("left out a part that looks like a tag"),
    CHANGED("shows it changed"),
}

/** Compares what a page shows with what was typed, letting through what sites rightly do to a text. */
internal object RecordTexts {
    private val ENTITY = Regex("&(amp|lt|gt|quot|apos|#\\d{1,4}|#x[0-9a-f]{1,4});", RegexOption.IGNORE_CASE)
    private val BLANKS = Regex("[\\s\\u00A0\\u200B]+")
    private val DOUBLE = Regex("[“”„«»]")
    private val SINGLE = Regex("[‘’‚]")
    private val EMOJI = Regex("[\\x{1F300}-\\x{1FAFF}\\uFE0F]")
    private val LOST = Regex("[?\\uFFFD]")
    private val FOREIGN = Regex("[^\\x00-\\x7F]")
    private val TAG = Regex("</?b>")

    data class Shown(
        val fault: TextFault?,
        val words: String,
    )

    /** What [page] shows of [typed]; null when it does not show it, or only a part that says there is more. */
    fun find(
        page: String,
        typed: RecordText,
    ): Shown? {
        val text = plain(page)
        val first = plain(typed.first)
        val wanted = plain(typed.whole)
        val head = first.removeSuffix(typed.code)
        val shown = mutableListOf<Shown>()
        var at = text.indexOf(typed.code)
        while (at >= 0) {
            val before = text.substring(maxOf(0, at - MAX_HEAD), at)
            when {
                before.endsWith(head) -> read(head + text.substring(at), wanted, plain(typed.last))?.let { shown += it }

                // "PÉ™tÉ™k": the wrong character set. An address that writes "petek" is right to.
                BROKEN_HEAD.containsMatchIn(before) -> shown += Shown(TextFault.LETTERS, (before + text.substring(at)).take(MAX_SHOWN))
            }
            at = text.indexOf(typed.code, at + 1)
        }
        // A page may name a thing shortly in one place as long as it shows it whole in another.
        return shown.firstOrNull { it.fault == null } ?: shown.firstOrNull()
    }

    /** What became of [typed] in a field that holds [value] now; null for nothing. */
    fun inField(
        value: String,
        typed: RecordText,
    ): TextFault? = if (plain(value) == plain(typed.whole)) null else find(value, typed)?.fault ?: TextFault.CHANGED

    private fun read(
        rest: String,
        wanted: String,
        last: String,
    ): Shown? {
        val end = rest.indexOf(last)
        // Another text of the same page may end the same way far below; a little longer than typed is still this one.
        val whole = if (end in 0..wanted.length * GROWN) rest.take(end + last.length) else null
        if (whole == null) {
            val same = rest.zip(wanted).takeWhile { (one, other) -> one == other }.size
            val after = rest.drop(same).trimStart()
            return when {
                (same - 1..same).any { it >= 0 && ENTITY.matchesAt(rest, it) } -> Shown(TextFault.ESCAPED, rest.take(MAX_SHOWN))
                after.startsWith("…") || after.startsWith("...") || (same >= wanted.length - last.length && after.startsWith(".")) -> null
                else -> Shown(TextFault.CUT, rest.take(same).trim().take(MAX_SHOWN))
            }
        }
        return Shown(faultOf(whole, wanted), whole.take(MAX_SHOWN))
    }

    private fun faultOf(
        shown: String,
        wanted: String,
    ): TextFault? {
        val untagged = blanks(TAG.replace(wanted, " "))
        return when {
            shown == wanted -> null

            // Some sites draw an emoji as a picture.
            shown == without(EMOJI, wanted) -> null

            ENTITY.containsMatchIn(shown) -> TextFault.ESCAPED

            blanks(shown) == untagged || without(EMOJI, shown) == without(EMOJI, untagged) -> TextFault.TAGS_GONE

            '\uFFFD' in shown || bare(shown) == bare(wanted) -> TextFault.LETTERS

            else -> TextFault.CHANGED
        }
    }

    /** Without the letters a wrong character set loses, and without what it puts in their place. */
    private fun bare(text: String): String = blanks(LOST.replace(FOREIGN.replace(text, ""), ""))

    private fun without(
        what: Regex,
        text: String,
    ): String = blanks(what.replace(text, ""))

    private fun blanks(text: String): String = BLANKS.replace(text, " ").trim()

    private fun plain(text: String): String =
        blanks(text)
            .lowercase(Locale.ROOT)
            .replace("\u0307", "")
            .replace('ı', 'i')
            .replace(DOUBLE, "\"")
            .replace(SINGLE, "'")
            .replace("\uFE0F", "")

    private val BROKEN_HEAD = Regex("(?<!\\S)p(?!etek )\\S{1,4}t\\S{1,4}k $")
    private const val MAX_HEAD = 24
    private const val GROWN = 3
    private const val MAX_SHOWN = 120
}
