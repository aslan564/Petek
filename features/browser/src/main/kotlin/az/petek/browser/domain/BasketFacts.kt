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

/**
 * What a shop's page lets a visitor put into a basket and what a basket holds. Every number is the mark of a button or a
 * field, addressed by [selector] until the facts are read again; null when there is none or it cannot be pressed now.
 */
data class BasketFacts(
    val rows: List<BasketRow>,
    /** The button that opens the basket, and how many things it says are in it. */
    val opener: Int? = null,
    val number: Int? = null,
    /** The field for a coupon or a promotion code and the button beside it. */
    val codeField: Int? = null,
    val applyCode: Int? = null,
    /** The way from the basket to the payment. */
    val pay: Int? = null,
) {
    companion object {
        fun selector(mark: Int): String = "[data-petek-basket=\"$mark\"]"
    }
}

/** A product that can be bought ([add]) or a line of the basket, with its [texts] one by one. */
data class BasketRow(
    val name: String,
    val texts: List<String>,
    val quantity: String? = null,
    val field: Int? = null,
    val add: Int? = null,
    val plus: Int? = null,
    val minus: Int? = null,
    val remove: Int? = null,
)
