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

import java.time.LocalDate

/**
 * The step of a form in several parts ("Personal", "Account", "Review"): a form whose button only leads on. What is typed
 * into it to see the part behind it is made up here and never leaves the browser.
 */
object FormSteps {
    private val ONWARD =
        Regex(
            "(?:next|continue|proceed)(?: step| to .{1,30})?|(?:növbəti|davam(?: et)?|irəli)(?: addım)?|" +
                "далее|продолжить|следующий(?: шаг)?|(?:sonraki(?: adım)?|devam(?: et)?|ileri)|următorul|continuă|înainte",
            RegexOption.IGNORE_CASE,
        )
    private val BACK =
        Regex(
            "(?:go )?back|prev(?:ious)?(?: step)?|geri(?: qayıt)?|əvvəlki(?: addım)?|назад|предыдущий(?: шаг)?|önceki(?: adım)?|înapoi",
            RegexOption.IGNORE_CASE,
        )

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
    private val AGE = Regex("\\bage\\b|yaş|возраст|vârst", RegexOption.IGNORE_CASE)
    private val POST_CODE = Regex("\\bzip\\b|postal|post ?code|poçt indeks|индекс|posta kodu", RegexOption.IGNORE_CASE)

    /** Whether a button named [name] leads to the next part of a form. */
    fun leadsOn(name: String): Boolean = ONWARD.matches(name.trim(' ', '→', '›', '»', '>', '.', '\n', '\t'))

    fun leadsBack(name: String): Boolean = BACK.matches(name.trim(' ', '←', '‹', '«', '<', '.', '\n', '\t'))

    fun turnsPages(name: String): Boolean = PAGES.matches(name.trim(' ', '←', '→', '‹', '›', '«', '»', '<', '>', '.', '\n', '\t'))

    /** Harmless values for the fields of [form] by selector; a field that is best left as it is has none. */
    fun values(
        form: FormModel,
        today: LocalDate,
    ): Map<String, String> = form.fields.mapNotNull { field -> valueOf(field, today)?.let { field.selector to it } }.toMap()

    private fun valueOf(
        field: FieldModel,
        today: LocalDate,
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
                if (AGE.containsMatchIn(words)) "30" else "1"
            }

            "date" -> {
                today.plusDays(1).toString()
            }

            "url" -> {
                "https://example.com"
            }

            "select" -> {
                field.options.firstOrNull()
            }

            "text", "textarea", "search" -> {
                when {
                    MAIL.containsMatchIn(words) -> ADDRESS
                    PHONE.containsMatchIn(words) -> NUMBER
                    POST_CODE.containsMatchIn(words) -> "10001"
                    AGE.containsMatchIn(words) -> "30"
                    else -> "Petek"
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
