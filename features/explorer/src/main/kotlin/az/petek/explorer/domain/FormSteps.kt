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

import az.petek.browser.domain.FieldExample
import az.petek.browser.domain.FieldWords
import az.petek.browser.domain.FormParts
import java.time.LocalDate

/**
 * The step of a form in several parts ("Personal", "Account", "Review"): a form whose button only leads on. What is typed
 * into it to see the part behind it is made up here and never leaves the browser.
 */
object FormSteps {
    /** "Previous result", "Next page": it turns the pages of the list below the field. */
    private val PAGES =
        Regex(
            "(?:(?:go )?to )?(?:the )?(?:next|prev(?:ious)?|first|last) (?:page|result|item|row|record)s?|" +
                "(?:növbəti|əvvəlki|ilk|son) (?:səhifə|nəticə)(?:lər)?|" +
                "(?:следующ|предыдущ|перв|последн)\\p{L}+ (?:страниц|результат)\\p{L}*|" +
                "(?:sonraki|önceki|ilk|son) (?:sayfa|sonuç)(?:lar)?",
            RegexOption.IGNORE_CASE,
        )
    private val MAIL = Regex("e-?mail|e-?poçt|почт|e-?posta", RegexOption.IGNORE_CASE)
    private val PHONE = Regex("phone|mobile|telefon|mobil|телефон", RegexOption.IGNORE_CASE)

    /** Whether a button named [name] leads to the next part of a form. */
    fun leadsOn(name: String): Boolean = FormParts.leadsOn(name)

    fun leadsBack(name: String): Boolean = FormParts.leadsBack(name)

    fun turnsPages(name: String): Boolean = PAGES.matches(name.trim(' ', '←', '→', '‹', '›', '«', '»', '<', '>', '.', '\n', '\t'))

    /** Harmless values for the fields of [form] by selector; a field that is best left as it is has none. */
    fun values(
        form: FormModel,
        today: LocalDate,
    ): Map<String, String> {
        // A stay ends after it began: every next day of the form is a later one.
        var day = today
        return form.fields
            .mapNotNull { field ->
                val isDay = field.type == "date" || (field.type == "text" && FieldExample.day(field.example, day) != null)
                val isBirth = isDay && FieldWords.BIRTH.containsMatchIn("${field.label} ${field.name}")
                if (isDay && !isBirth) day = day.plusDays(1)
                valueOf(field, if (isBirth) FieldWords.BIRTHDAY else day)?.let { field.selector to it }
            }.toMap()
    }

    private fun valueOf(
        field: FieldModel,
        day: LocalDate,
    ): String? {
        val words = "${field.label} ${field.name}"
        return when (field.type) {
            "email" -> {
                ADDRESS
            }

            "password" -> {
                SECRET
            }

            "tel" -> {
                NUMBER
            }

            "number" -> {
                if (FieldWords.AGE.containsMatchIn(words)) FieldWords.usualAge(words) else "1"
            }

            "date" -> {
                day.toString()
            }

            "url" -> {
                "https://example.com"
            }

            "select" -> {
                field.options.firstOrNull()
            }

            "text", "textarea", "search" -> {
                when {
                    MAIL.containsMatchIn(words) -> {
                        ADDRESS
                    }

                    PHONE.containsMatchIn(words) -> {
                        NUMBER
                    }

                    FieldWords.POST_CODE.containsMatchIn(words) -> {
                        FieldWords.USUAL_POST_CODE
                    }

                    FieldWords.AGE.containsMatchIn(words) -> {
                        FieldWords.usualAge(words)
                    }

                    FieldExample.isTelephone(field.example) -> {
                        NUMBER
                    }

                    else -> {
                        FieldExample.day(field.example, day) ?: FieldExample.code(field.example, FieldWords.CODE.containsMatchIn(words))
                            ?: if (FieldExample.isNumber(field.example)) "1" else "Petek"
                    }
                }
            }

            else -> {
                null
            }
        }
    }

    private const val ADDRESS = "petek@example.com"
    private const val SECRET = "Petek-secret-7"
    private const val NUMBER = "+15550001234"
}
