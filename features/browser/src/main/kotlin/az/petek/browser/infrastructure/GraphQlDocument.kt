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

package az.petek.browser.infrastructure

/** One GraphQL document, read as far as it takes to know which kinds of operations it holds. */
internal class GraphQlDocument(
    private val text: String,
) {
    private var at = 0
    private var braces = 0
    private var brackets = 0
    private var definitions = 0

    /** Inside a definition, from its first word to its last brace. */
    private var begun = false
    private var opened = false

    /**
     * Whether the document is whole and has nothing but queries and fragments. With [named], a query has to say that it is
     * one: `{status}` beside other fields may be anything.
     */
    fun onlyAsks(named: Boolean): Boolean {
        while (at < text.length) {
            val sign = text[at]
            val fits =
                when {
                    sign.isWhitespace() || sign == ',' || sign == BYTE_ORDER_MARK -> skip(1)
                    sign == '#' -> skip(text.indexOfAny(LINE_ENDS, at).let { if (it < 0) text.length else it } - at)
                    brackets > 0 -> argument(sign)
                    sign.isLetter() || sign == '_' -> word()
                    else -> structure(sign, named)
                }
            if (!fits) return false
        }
        return definitions > 0 && !begun && brackets == 0
    }

    private fun skip(signs: Int): Boolean {
        at += signs
        return true
    }

    private fun argument(sign: Char): Boolean {
        if (sign == '"') return string()
        if (sign in "([{") brackets++
        if (sign in ")]}") brackets--
        return skip(1)
    }

    private fun string(): Boolean {
        val quote = if (text.startsWith(BLOCK, at)) BLOCK else "\""
        at += quote.length
        while (at < text.length && !text.startsWith(quote, at)) {
            at +=
                when {
                    text[at] != '\\' -> 1

                    quote != BLOCK -> 2

                    // A block of text knows this one escape; any other backslash stands for itself.
                    text.startsWith(BLOCK, at + 1) -> 1 + BLOCK.length

                    else -> 1
                }
        }
        at += quote.length
        return at <= text.length
    }

    private fun word(): Boolean {
        val from = at
        while (at < text.length && (text[at].isLetterOrDigit() || text[at] == '_')) at++
        opened = false
        if (begun) return true
        begun = text.substring(from, at) in ASKING
        return begun
    }

    private fun structure(
        sign: Char,
        named: Boolean,
    ): Boolean {
        val fits =
            when (sign) {
                '{' -> open(named)
                '}' -> close()
                '(' -> begun.also { brackets++ }
                else -> begun && sign in "@:."
            }
        opened = sign == '{'
        return fits && skip(1)
    }

    private fun open(named: Boolean): Boolean {
        if (!begun && named) return false
        begun = true
        braces++
        return true
    }

    private fun close(): Boolean {
        if (opened || braces == 0) return false
        braces--
        if (braces == 0) {
            begun = false
            definitions++
        }
        return true
    }

    private companion object {
        const val BLOCK = "\"\"\""
        const val BYTE_ORDER_MARK = '\uFEFF'
        val LINE_ENDS = charArrayOf('\n', '\r')
        val ASKING = setOf("query", "fragment")
    }
}
