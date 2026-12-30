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

package az.petek.browser.domain

import java.time.LocalDate

/** Fields that take one kind of value only, by the words on them, and a value every site takes there. */
object FieldWords {
    /** "Yaşayış ünvanı" (home address) begins like an age and is none. */
    val AGE =
        Regex(
            "(?<!\\p{L})(?:age|yaş(?:ı|ınız|ınızı|ım|ınızı girin)?|возраст\\p{L}*|vârst\\p{L}*)(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )
    val POST_CODE =
        Regex("(?<!\\p{L})zip(?!\\p{L})|postal|post ?code|poçt indeks|индекс|posta kodu", RegexOption.IGNORE_CASE)

    /** A coupon has a button of its own, beside it, and takes no words of a tester's. */
    val COUPON =
        Regex("promo(?!t)|coupon|voucher|discount code|gift ?card|kupon|промокод|купон|indirim kodu|endirim kodu", RegexOption.IGNORE_CASE)

    /** "CVV", "PIN", "SMS-код": digits that count nothing. */
    val CODE = Regex("(?<!\\p{L})(?:cvv2?|cvc2?|csc|pin|code|kodu?|код)(?!\\p{L})", RegexOption.IGNORE_CASE)
    val BIRTH =
        Regex(
            "birth(?!day (?:party|event|cake))|(?<!\\p{L})(?:dob(?!\\p{L})|doğum|doğulduğ|təvəllüd|рожден)",
            RegexOption.IGNORE_CASE,
        )

    /** The birthday of a grown person. */
    val BIRTHDAY: LocalDate = LocalDate.of(1990, 1, 15)
    private val CHILD =
        Regex("child|(?<!\\p{L})kids?(?!\\p{L})|uşa[qğ]|реб[её]н|(?<!\\p{L})дет(?:и|ей|ск)|çocu[kğ]", RegexOption.IGNORE_CASE)
    private const val CHILDS_AGE = "5"

    /** An age that fits the field called [words]; a child of thirty is refused by a working site. */
    fun usualAge(words: String): String = if (CHILD.containsMatchIn(words)) CHILDS_AGE else USUAL_AGE

    private const val USUAL_AGE = "30"
    const val USUAL_POST_CODE = "10001"
}
