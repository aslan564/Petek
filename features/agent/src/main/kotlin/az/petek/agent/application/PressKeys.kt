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

package az.petek.agent.application

/**
 * The keys the agent may press. `press` is for named keys (Enter, Escape, the arrows) and shortcuts with Control, Alt
 * or Meta. A single printable character, with or without Shift, is text: pressed one at a time it would type what
 * `type` checks (an outside address, a secret's value) without that check, so it is refused and `type` is named.
 */
internal object PressKeys {
    const val REFUSAL =
        "press takes a named key such as Enter or Tab, or a shortcut such as Control+A; type text with type"

    private val NAMED =
        setOf(
            "Enter",
            "Tab",
            "Escape",
            "Backspace",
            "Delete",
            "Insert",
            "Space",
            "ArrowUp",
            "ArrowDown",
            "ArrowLeft",
            "ArrowRight",
            "Home",
            "End",
            "PageUp",
            "PageDown",
        ) + (1..12).map { "F$it" }

    private val SHORTCUT_MODIFIERS = setOf("Control", "Alt", "Meta", "ControlOrMeta")
    private val MODIFIERS = SHORTCUT_MODIFIERS + "Shift"

    fun allowed(key: String): Boolean {
        val parts = key.trim().split('+')
        // "Control++" presses "+": the last part is empty and the key is the "+" itself.
        val last = if (parts.size > 1 && parts.last().isEmpty()) "+" else parts.last()
        val modifiers = if (last == "+" && parts.size > 1) parts.dropLast(2) else parts.dropLast(1)
        if (last.isEmpty() || modifiers.any { it !in MODIFIERS }) return false
        if (last in NAMED) return true
        return last.length == 1 && modifiers.any { it in SHORTCUT_MODIFIERS }
    }
}
