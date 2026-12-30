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

import az.petek.browser.domain.AboutOthers
import az.petek.browser.domain.RecordCandidate

/** A button that starts something new on [page] without a form of its own: "New", "Create new view". */
data class Maker(
    val page: PageModel,
    val action: ActionModel,
)

/**
 * The buttons of a site a tester can build things of their own with, where the explorer saw no form behind them (`build_checks`):
 * they open a menu, a page to put something together on, or make the thing at once. A button with a form for a new record is
 * left to `record_checks` ([NewRecordForms]).
 */
object Makers {
    /** One per name, on the page the owner asked about first and then on the one nearest the start; none a visitor sees. */
    fun of(
        model: SiteModel,
        area: AskedArea = AskedArea.of(null, model.target),
    ): List<Maker> {
        val pages = model.pages.associateBy { it.id }
        val sent = model.pages.flatMap { page -> page.forms.flatMap { listOf(page.id to it.submitSelector, page.id to it.opener) } }.toSet()
        val openers =
            model.pages
                .flatMap { it.forms }
                .mapNotNull { it.opener }
                .toSet()
        return model.actions
            .filter { it.kind == ActionKind.CREATE && !it.onlyShows && startsSomethingNew(it.name) }
            .filter { (it.pageId to it.selector) !in sent && it.selector !in openers }
            .mapNotNull { action -> pages[action.pageId]?.let { Maker(it, action) } }
            .filter { (page, action) -> mayPress(page, action, area) }
            .sortedWith(
                compareByDescending<Maker> { area.of(it.action, it.page) }.thenBy { it.page.urlPattern.count { sign -> sign == '/' } },
            ).distinctBy {
                it.action.name
                    .trim()
                    .lowercase()
            }
    }

    private fun mayPress(
        page: PageModel,
        action: ActionModel,
        area: AskedArea,
    ): Boolean =
        area.mayWorkOn(page) && SiteModelAccumulator.ANONYMOUS !in page.reachableBy &&
            !LinkPolicy.looksIrreversible(action.name, action.selector) && !MaySend.cancels(action.name) &&
            AboutOthers.refusal(RecordCandidate(page = page.urlPattern, button = action.name, fields = emptyList(), listed = false)) == null

    /** "New", "+ New question", "Create new Company", "Yeni panel", "Panel yarat"; "New messages (3)" and "Add to favorites" are not. */
    internal fun startsSomethingNew(name: String): Boolean = STARTS.matches(name.trim()) && !NO_THING.containsMatchIn(name)

    private const val THING = "(?: \\p{L}+){0,3}"
    private val STARTS =
        Regex(
            "[^\\p{L}]*(?:(?:create(?: an?)?(?: new)?|new|add(?: an?)?(?: new)?)$THING|yeni$THING|" +
                "(?:\\p{L}+ ){0,3}(?:yarat|əlavə et|oluştur|ekle)|(?:создать|добавить|новый|новая|новое)$THING)[^\\p{L}\\d]*",
            RegexOption.IGNORE_CASE,
        )

    /** What is added to a thing or to how it is shown, what is only news, and what is somebody's rather than something. */
    private val NO_THING =
        Regex(
            "(?<!\\p{L})(?:to|from|filters?|sort|columns?|fields?|reactions?|comments?|messages?|updates?|accounts?|orders?|payments?|" +
                "passwords?|keys?|tokens?|version|releases? notes|what|" +
                "süzgəc|sütun|sahə|şərh|mesaj\\p{L}*|hesab|sifariş|parol|фильтр|столбец|поле|комментарий|сообщени\\p{L}*|" +
                "аккаунт|заказ|пароль|" +
                "filtre|sütunu?|alan|yorum|hesap|sipariş|şifre)(?!\\p{L})",
            RegexOption.IGNORE_CASE,
        )
}
