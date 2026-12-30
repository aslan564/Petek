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

import az.petek.browser.domain.PageElement
import az.petek.browser.domain.PageSnapshot

/**
 * Removes the current values of a page's secret fields from text captured from that page (AGENTS.md rule 10).
 * Needed because Playwright's ARIA snapshot prints every textbox value, password fields included
 * (`- textbox "Şifrə": hunter2`).
 *
 * Two passes: textbox lines of an ARIA snapshot whose value *is* a secret get the value masked, however short;
 * elsewhere, every occurrence of a secret of at least [MIN_FREE_TEXT_LENGTH] characters is masked. The length floor
 * keeps a one- or two-character value from shredding unrelated text.
 */
internal object SecretRedactor {
    const val MASK = "******"
    const val MIN_FREE_TEXT_LENGTH = 4

    private val textboxLine = Regex("""^(\s*- textbox(?: "(?:[^"\\]++|\\.)*+")?(?: \[[^\]]*])*: )(.+)$""")

    fun redactAriaSnapshot(
        yaml: String,
        secrets: Collection<String>,
    ): String {
        val wanted = secrets.filter { it.isNotEmpty() }.toSet()
        if (wanted.isEmpty()) return yaml
        val maskedValues =
            yaml.lines().joinToString("\n") { line ->
                val match = textboxLine.matchEntire(line) ?: return@joinToString line
                val (prefix, value) = match.destructured
                if (unquoted(value) in wanted) prefix + MASK else line
            }
        return redactText(maskedValues, wanted)
    }

    /**
     * Masks [secrets] in everything a snapshot shows the agent: an element value that *is* a secret, however short,
     * and longer secrets anywhere in names, values, the title, the URL and the visible text.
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
            elements = snapshot.elements.map { redactElement(it, wanted) },
            frames =
                snapshot.frames.map { frame ->
                    frame.copy(
                        label = redactText(frame.label, wanted),
                        elements = frame.elements.map { redactElement(it, wanted) },
                        text = redactText(frame.text, wanted),
                        address = redactText(frame.address, wanted),
                    )
                },
            visibleText = redactText(snapshot.visibleText, wanted),
            dialogText = redactText(snapshot.dialogText, wanted),
        )
    }

    private fun redactElement(
        element: PageElement,
        secrets: Set<String>,
    ): PageElement =
        element.copy(
            name = redactText(element.name, secrets),
            description = element.description?.let { redactText(it, secrets) },
            section = element.section?.let { redactText(it, secrets) },
            value = element.value?.let { value -> if (value in secrets) MASK else redactText(value, secrets) },
        )

    fun redactText(
        text: String,
        secrets: Collection<String>,
    ): String =
        secrets
            .filter { it.length >= MIN_FREE_TEXT_LENGTH }
            .sortedByDescending { it.length }
            .fold(text) { redacted, secret -> redacted.replace(secret, MASK) }

    /** YAML double-quoted scalars escape `"` and `\`; plain scalars are taken as they are. */
    private fun unquoted(value: String): String =
        if (value.length >= 2 && value.startsWith('"') && value.endsWith('"')) {
            value.substring(1, value.length - 1).replace("\\\"", "\"").replace("\\\\", "\\")
        } else {
            value
        }
}
