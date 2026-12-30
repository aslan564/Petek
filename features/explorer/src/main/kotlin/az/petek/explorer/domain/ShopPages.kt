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

/** The pages whose buttons put something into a basket; one that buys at once is none, as pressing it may place an order. */
object ShopPages {
    private val BUYS =
        Regex(
            "(?:add|put) (?:it )?(?:to|in|into) (?:the |your |my )?(?:cart|basket|bag|order)|səbətə (?:at|əlavə et)|səbətə|" +
                "(?:добавить )?в корзину|sepete (?:ekle|at)",
            RegexOption.IGNORE_CASE,
        )
    private val ADDS = Regex("add|əlavə et|добавить|ekle", RegexOption.IGNORE_CASE)

    private val BASKET =
        Regex(
            "(?<!\\p{L})(?:my|shopping)?(?:cart|bag|basket)s?(?!\\p{L})|checkout|səbət|sebet|zənbil|корзин|sepet",
            RegexOption.IGNORE_CASE,
        )

    /** Whether [pattern] looks like the address of a basket, or of what comes after it. */
    fun isBasket(pattern: String): Boolean = BASKET.containsMatchIn(Keywords.readable(pattern))

    /** Those that name the basket first: a button that says no more than "Add" may mean anything. */
    fun of(model: SiteModel): List<PageModel> =
        model.actions
            .filter { BUYS.matches(it.name.trim()) || ADDS.matches(it.name.trim()) }
            .sortedBy { if (BUYS.matches(it.name.trim())) 0 else 1 }
            .mapNotNull { action -> model.pages.firstOrNull { it.id == action.pageId } }
            .distinctBy { it.id }
            .filterNot { LinkPolicy.isAdminPage(it.urlPattern) }
}
