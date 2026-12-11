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

import az.petek.browser.domain.PageSnapshot

/**
 * Removes the current values of a page's secret fields from text captured from that page (AGENTS.md rule 10).
 * Needed because Playwright's ARIA snapshot prints every textbox value, password fields included
 * (`- textbox "Şifrə": hunter2`).
 *
 * A password field whose value is a secret is masked however short the value is. A value that merely equals the
 * password (an e-mail, a name, the page title) stays. [redactText] still masks a secret inside a request or response
 * body. The length floor keeps a one- or two-character secret from shredding that body.
 */
internal object SecretRedactor {
    const val MASK = "******"
    const val MIN_FREE_TEXT_LENGTH = 4

    private val textboxLine = Regex("""^(\s*- textbox(?: "(?:[^"\\]|\\.)*")?(?: \[[^\]]*])*: )(.+)$""")

    fun redactAriaSnapshot(
        yaml: String,
        secrets: Collection<String>,
    ): String {
        val wanted = secrets.filter { it.isNotEmpty() }.toSet()
        if (wanted.isEmpty()) return yaml
        val fields =
            yaml.lines().joinToString("\n") { line ->
                val match = textboxLine.matchEntire(line) ?: return@joinToString line
                val (prefix, value) = match.destructured
                if (unquoted(value) in wanted && passwordField(prefix)) prefix + MASK else line
            }
        return redactText(fields, wanted)
    }

    /**
     * Masks [secrets] in everything a snapshot shows the agent. A password field is masked however short its value is.
     * A secret of [MIN_FREE_TEXT_LENGTH] or more is masked in the address, the title, names, other values and the
     * visible text, so a typed password that the page echoes or puts in the URL does not reach the model. A shorter
     * secret stays outside its password field, so a value that merely equals it (an e-mail of one or two characters)
     * is left as written.
     */
    fun redactSnapshot(
        snapshot: PageSnapshot,
        secrets: Collection<String>,
    ): PageSnapshot {
        val wanted = secrets.filter { it.isNotEmpty() }.toSet()
        if (wanted.isEmpty()) return snapshot
        return snapshot.copy(
            url = redactText(snapshot.url, wanted),
            title = redactText(snapshot.title, wanted),
            visibleText = redactText(snapshot.visibleText, wanted),
            elements =
                snapshot.elements.map { element ->
                    val value = element.value
                    element.copy(
                        name = redactText(element.name, wanted),
                        value =
                            when {
                                value != null && value in wanted && passwordField(element.name) -> MASK
                                value != null -> redactText(value, wanted)
                                else -> null
                            },
                    )
                },
        )
    }

    fun redactText(
        text: String,
        secrets: Collection<String>,
    ): String =
        secrets
            .filter { it.length >= MIN_FREE_TEXT_LENGTH }
            .sortedByDescending { it.length }
            .fold(text) { redacted, secret -> redacted.replace(secret, MASK) }

    /** A password field, by its accessible name. Other fields keep a value even when it equals the password. */
    private fun passwordField(label: String): Boolean = PASSWORD_FIELD.containsMatchIn(label)

    private val PASSWORD_FIELD = Regex("password|parol|şifrə|sifrə|şifre", RegexOption.IGNORE_CASE)

    /** YAML double-quoted scalars escape `"` and `\`; plain scalars are taken as they are. */
    private fun unquoted(value: String): String =
        if (value.length >= 2 && value.startsWith('"') && value.endsWith('"')) {
            value.substring(1, value.length - 1).replace("\\\"", "\"").replace("\\\\", "\\")
        } else {
            value
        }
}
