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

import az.petek.browser.domain.BasketFacts
import az.petek.browser.domain.BasketRow

/** Reads what `basket-facts.js` returned; every text of the page passes [redact]. */
internal object BasketFactsReading {
    fun of(
        raw: Map<*, *>,
        redact: (String) -> String,
    ): BasketFacts {
        val opener = raw["opener"] as? Map<*, *>
        val code = raw["code"] as? Map<*, *>
        return BasketFacts(
            rows =
                (raw["rows"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().map { row ->
                    BasketRow(
                        name = redact(row["name"] as? String ?: ""),
                        texts = (row["texts"] as? List<*>).orEmpty().filterIsInstance<String>().map(redact),
                        quantity = row["quantity"] as? String,
                        field = number(row["field"]),
                        add = number(row["add"]),
                        plus = number(row["plus"]),
                        minus = number(row["minus"]),
                        remove = number(row["remove"]),
                    )
                },
            opener = number(opener?.get("ref")),
            number = number(opener?.get("number")),
            codeField = number(code?.get("field")),
            applyCode = number(code?.get("apply")),
            pay = number(raw["pay"]),
        )
    }

    private fun number(value: Any?): Int? = (value as? Number)?.toInt()
}
