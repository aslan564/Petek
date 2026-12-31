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

import az.petek.browser.domain.AccessFacts
import az.petek.browser.domain.FaintText

/** Reads what `access-facts.js` returned into [AccessFacts]; texts pass through [redact], anything malformed is left out. */
internal object AccessFactsReading {
    fun of(
        raw: Map<*, *>,
        redact: (String) -> String,
    ): AccessFacts {
        fun texts(value: Any?) = (value as? List<*>).orEmpty().filterIsInstance<String>().map(redact)
        val controls = raw["unnamedControls"] as? Map<*, *>
        val mouse = raw["mouseOnly"] as? Map<*, *>
        return AccessFacts(
            unnamedFields = texts(raw["unnamedFields"]),
            unnamedControls = (controls?.get("count") as? Number)?.toInt() ?: 0,
            nearUnnamed = texts(controls?.get("near")),
            signs = texts(raw["signs"]),
            mouseOnly = (mouse?.get("count") as? Number)?.toInt() ?: 0,
            firstMouseOnly = texts(mouse?.get("first")),
            tabJump = texts(raw["tabJumps"]).takeIf { it.size == 2 }?.let { it[0] to it[1] },
            starred = texts(raw["starred"]),
            faint =
                (raw["faint"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().mapNotNull {
                    FaintText(
                        redact(it["text"] as? String ?: return@mapNotNull null),
                        (it["ratio"] as? Number)?.toDouble() ?: return@mapNotNull null,
                    )
                },
        )
    }
}
