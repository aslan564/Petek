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
 * Two open fields that narrow what a page shows to the numbers between them ([BrowserSession.rangeFilters]): "Min" and "Max",
 * "Price from" and "to". Read by code only.
 */
data class RangeFilter(
    /**
     * What the two are for, in small letters and without the words for the ends: "price" of "Price from" and "to". Empty when the
     * page does not say it, or says two things.
     */
    val name: String,
    /** The selector of the field for the least number, and of the one for the most. */
    val least: String,
    val most: String,
    /** The button that applies the two; null when there is none, empty when nobody can tell which. */
    val submit: String? = null,
    /** The fields take any text, so a number can be typed there with its signs. */
    val takesText: Boolean = false,
)
