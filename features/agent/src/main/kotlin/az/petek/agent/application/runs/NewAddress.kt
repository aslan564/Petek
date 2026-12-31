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

package az.petek.agent.application.runs

/** Where a thing's form stands after an edit gave the thing another address: many sites make the address of the name. */
internal object NewAddress {
    private val EDITS = Regex("/_?edit(?:[/?]|$)|[?&]action=_?edit(?:&|$)", RegexOption.IGNORE_CASE)

    private val REMOVES = Regex("delete|remove|destroy|/sil(?:in)?(?:/|$)|удал|/kaldir", RegexOption.IGNORE_CASE)

    fun sameSite(
        address: String,
        other: String,
    ): Boolean = originOf(address) == originOf(other)

    fun pathOf(address: String): String =
        address
            .substringBefore('#')
            .substringBefore('?')
            .let { if ("://" in it) "/" + it.substringAfter("://").substringAfter('/', "") else it }
            .trimEnd('/')

    /**
     * The address of [page], a form of the thing, once the thing itself stands at [landed]: `/wiki/Tea/edit` becomes
     * `/wiki/Green-tea/edit`. Null when the two differ in more than the one part the name is in.
     */
    fun of(
        page: String,
        landed: String,
    ): String? {
        val old = pathOf(page).split('/')
        val new = pathOf(landed).split('/')
        if (RunTrace.PRESSED in page || RunTrace.PASSED in page || new.size > old.size) return null
        val other = new.indices.filter { old[it] != new[it] }.singleOrNull() ?: return null
        val path = old.toMutableList().also { it[other] = new[other] }.joinToString("/")
        return originOf(landed) + path + page.substringBefore('#').substringAfter('?', "").let { if (it.isEmpty()) "" else "?$it" }
    }

    /** Whether [link], found on the page at [landed], leads to a form of the same site that edits. */
    fun edits(
        link: String,
        landed: String,
    ): Boolean {
        val address = afterOrigin(link.substringBefore('#'))
        return sameSite(link, landed) && EDITS.containsMatchIn(address) && !REMOVES.containsMatchIn(address)
    }

    private fun afterOrigin(url: String): String = "/" + url.substringAfter("://").substringAfter('/', "")

    private fun originOf(url: String): String = url.split('/').take(3).joinToString("/")
}
