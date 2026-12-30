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
 * The `robots.txt` rules that apply to the explorer. The group naming the `petek` user agent wins, otherwise the `*`
 * group. Rules follow the common (RFC 9309) reading: the longest matching `Allow`/`Disallow` path wins, `Allow` wins a
 * tie, `*` matches any characters and a trailing `$` anchors the end. An empty `Disallow:` allows everything.
 */
class RobotsRules private constructor(
    private val rules: List<Rule>,
) {
    private data class Rule(
        val allow: Boolean,
        val path: String,
    )

    /** Number of disallow rules in effect (for the owner: "robots.txt kept N paths out"). */
    val disallowCount: Int get() = rules.count { !it.allow }

    /** Whether the explorer may visit [path] (a raw path, optionally with query). */
    fun allows(path: String): Boolean {
        val target = escaped(path.ifEmpty { "/" })
        val winner =
            rules
                .filter { covers(it.path, target) }
                .maxWithOrNull(compareBy<Rule> { it.path.length }.thenBy { it.allow })
        return winner?.allow ?: true
    }

    companion object {
        val NONE: RobotsRules = RobotsRules(emptyList())

        /** Nothing may be visited: what is kept to while nobody knows the site's rules. */
        val ALL_CLOSED: RobotsRules = RobotsRules(listOf(Rule(allow = false, path = "/")))

        const val AGENT = "petek"

        fun parse(
            text: String,
            agent: String = AGENT,
        ): RobotsRules {
            val groups = groups(text)
            val own = groups.filter { group -> group.agents.any { it.isNotEmpty() && it != "*" && agent.lowercase().contains(it) } }
            val chosen = own.ifEmpty { groups.filter { "*" in it.agents } }
            return RobotsRules(chosen.flatMap { it.rules })
        }

        private class Group(
            val agents: MutableList<String> = mutableListOf(),
            val rules: MutableList<Rule> = mutableListOf(),
        )

        private fun groups(text: String): List<Group> {
            val groups = mutableListOf<Group>()
            var current: Group? = null
            var readingAgents = false
            val lines = text.removePrefix(BYTE_ORDER_MARK).lineSequence().map { it.substringBefore('#').trim() }
            lines.filter { it.contains(':') }.forEach { line ->
                val key = line.substringBefore(':').trim().lowercase()
                val value = line.substringAfter(':').trim()
                when (key) {
                    "user-agent" -> {
                        val group = current?.takeIf { readingAgents } ?: Group().also(groups::add)
                        group.agents.add(value.lowercase())
                        current = group
                        readingAgents = true
                    }

                    "allow", "disallow" -> {
                        readingAgents = false
                        if (value.isNotEmpty()) current?.rules?.add(Rule(key == "allow", escaped(value)))
                    }

                    else -> {
                        readingAgents = false
                    }
                }
            }
            return groups
        }

        /** What some editors put before the first line. */
        private const val BYTE_ORDER_MARK = "\uFEFF"
        private const val ESCAPE_LENGTH = 3
        private const val HEX = 16

        /**
         * [path] in the one form an address has: letters outside ASCII as the escapes of their UTF-8 bytes, escapes with capitals,
         * and none where the sign itself says the same. A rule may be written either way, and so may a link (RFC 9309, 2.2.2).
         */
        private fun escaped(path: String): String =
            buildString {
                var at = 0
                while (at < path.length) {
                    val code = if (path[at] == '%') path.substring(at + 1, minOf(at + ESCAPE_LENGTH, path.length)) else ""
                    val byte = code.takeIf { it.length == 2 && it.all { sign -> sign.digitToIntOrNull(HEX) != null } }?.toInt(HEX)
                    val sign = path.codePointAt(at)
                    when {
                        byte != null && byte < ASCII && (byte.toChar().isLetterOrDigit() || byte.toChar() in "-._~") -> {
                            append(byte.toChar())
                        }

                        byte != null -> {
                            append('%').append(code.uppercase())
                        }

                        sign < ASCII -> {
                            append(path[at])
                        }

                        else -> {
                            String(Character.toChars(sign)).toByteArray(Charsets.UTF_8).forEach { append("%%%02X".format(it)) }
                        }
                    }
                    at += if (byte != null) ESCAPE_LENGTH else Character.charCount(sign)
                }
            }

        private const val ASCII = 0x80

        /** Each part between two `*` is looked for once, from left to right, so no rule of a site can keep this busy. */
        private fun covers(
            rule: String,
            path: String,
        ): Boolean {
            val anchored = rule.endsWith("$")
            val parts = rule.removeSuffix("$").split('*')
            if (!path.startsWith(parts.first())) return false
            var at = parts.first().length
            for (part in parts.drop(1).dropLast(1)) {
                at = path.indexOf(part, at).takeIf { it >= 0 }?.plus(part.length) ?: return false
            }
            if (parts.size == 1) return !anchored || at == path.length
            val last = parts.last()
            return if (anchored) path.length - last.length >= at && path.endsWith(last) else path.indexOf(last, at) >= 0
        }
    }
}
