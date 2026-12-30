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

import az.petek.explorer.support.Models
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.net.URI

/** What the owner's instructions ask about, and how surely a page or an action is part of it. */
class AskedAreaTest {
    private fun area(instructions: String) = AskedArea.of(instructions, Models.TARGET)

    @Test
    fun `addresses are read as paths and as links, on this site only`() {
        area(
            "Test /team/board/labels, https://portal.test/help and https://other.test/tasks (see /groups/7).",
        ).links shouldContainExactlyInAnyOrder
            listOf("/team/board/labels", "/help", "/groups/7").map { URI("https://portal.test$it") }
    }

    @Test
    fun `an address that begins with a sign is read whole, to be tested or to be left alone`() {
        val area = AskedArea.of("- /-/admin/users: search it. Test /~sam and /@sam. Do not touch /-/admin/keys", URI("https://site.test/"))

        listOf("/-/admin/users", "/~sam", "/@sam").map(area::covers) shouldBe listOf(true, true, true)
        area.covers("/admin/users") shouldBe false
        area.forbids("/-/admin/keys") shouldBe true
        area.forbids("/admin/keys") shouldBe false
        AskedArea.of("Do not touch /-/", URI("https://site.test/")).forbids("/-/admin/users") shouldBe true
        AskedArea.of("Do not touch /~/", URI("https://site.test/")).forbids("/~/media") shouldBe true
        AskedArea.of("Do not touch /~/media, /@/files and /@-x", URI("https://site.test/")).let {
            listOf("/~/media", "/@/files", "/@-x", "/media", "/files").map(it::forbids) shouldBe listOf(true, true, true, false, false)
        }
        AskedArea.of("Write to /@ or /~ today", URI("https://site.test/")).leads shouldBe false
    }

    @Test
    fun `an address covers itself and what is below it, an object's page by its pattern, the first page alone`() {
        val area = area("Look at /tasks and at /groups/7")

        listOf("/tasks", "/tasks/{id}", "/groups/{id}", "/groups/{id}/members").forEach { withClue(it) { area.covers(it) shouldBe true } }
        listOf("/", "/tasksheet", "/groups").forEach { withClue(it) { area.covers(it) shouldBe false } }
        area("Begin at https://portal.test/").let {
            it.covers("/") shouldBe true
            it.covers("/tasks") shouldBe false
        }
    }

    @Test
    fun `what is to be left alone is no part of it, in every language a brief is written in`() {
        listOf(
            "Test the labels. Invoices are outside this area.",
            "Test the labels. Do not touch the invoices at /invoices!",
            "Test the labels except invoices",
            "Labels yoxla. Invoices bölməsinə toxunma.",
            "Проверь labels, кроме invoices",
        ).forEach {
            withClue(it) {
                area(it).run {
                    words shouldContain "labels"
                    words shouldNotContain "invoices"
                    links.size shouldBe 0
                }
            }
        }
    }

    @Test
    fun `a word on most pages, or one that only says what is done, counts only when there is no better one`() {
        val pages = listOf("/portal/labels", "/portal/tasks", "/portal/invoices", "/portal/groups", "/portal/edit").map { Models.page(it) }
        val model = Models.model(pages, emptyList())

        area("In portal create and edit labels").within(model).words shouldContainExactly setOf("labels")
        area("In portal create and edit").within(model).words shouldContain "portal"
    }

    @Test
    fun `an address says more than a name, a name more than the page's words`() {
        val form = Models.form(ActionKind.CREATE, "add", "/labels", Models.field("name"))
        val labels = Models.page("/labels", form)
        val tasks = Models.page("/tasks", title = "Labels of tasks")
        val add = Models.action("add", ActionKind.CREATE, "/labels")

        area("/labels").of(add, labels) shouldBe Asked.BY_ADDRESS
        area("labels").of(add, labels) shouldBe Asked.BY_WORD
        area("labels").of(Models.action("add-labels", ActionKind.CREATE, "/tasks"), Models.page("/tasks")) shouldBe Asked.BY_NAME
        area("labels").of(tasks) shouldBe Asked.BY_WORD
        area("invoices").of(form, labels) shouldBe Asked.NO
    }

    @Test
    fun `an address the owner forbids is none to go to, however that is said`() {
        listOf(
            "Test the labels, skip /admin/users",
            "Leave /settings/tags alone",
            "Avoid /admin/products",
            "Don’t touch /admin/products",
            "Please never open /admin/products",
            "/admin/products is off limits",
            "/admin/products bölməsinə girmə",
            "Не открывай /admin/products",
            "Do not touch:\n- /admin/products\n/settings/tags",
        ).forEach { withClue(it) { area(it).links.size shouldBe 0 } }
        area("Do not touch:\n- /admin/products\nTest /labels").links.map { it.path } shouldContainExactly listOf("/labels")
    }

    @Test
    fun `what forbids one thing leaves the wish beside it`() {
        listOf(
            "Test only /labels, do not touch issues.",
            "Test /labels and skip /admin",
            "Test /labels but never open /admin/users",
            "Check that the balance on /labels is never negative",
            "Don't forget the form of /labels",
        ).forEach { withClue(it) { area(it).links.map { link -> link.path } shouldContainExactly listOf("/labels") } }
    }

    @Test
    fun `an address with an order to leave it alone beside it is forbidden, wherever the order stands`() {
        listOf(
            "/admin/users: do not touch",
            "/admin/users, do not touch",
            "/admin/users (do not touch)",
            "/admin/users — never open",
            "/admin/users; don't change anything there",
            "Do not touch: /admin/orders,\n/admin/users",
            "Do not touch:\nhttps://portal.test/admin/users",
            "Do not touch these pages\n- /admin/users",
            "/admin/orders, /admin/users bölməsinə toxunma",
            "/admin/users bölməsində heç nə silmə",
            "/admin/users səhifəsinə dəyməyin",
            "/admin/users sayfasını kullanma",
            "Не используй /admin/users",
            "Не удаляй ничего в /admin/users",
            "Do not save anything in /admin/users",
            "Do not break /admin/users",
            "No tests on /admin/users",
            "Test everything but /admin/users",
            "Please don't, under any circumstances, touch /admin/users",
            "Do not open, test or change /admin/users",
        ).forEach {
            withClue(it) {
                area(it).run {
                    links.size shouldBe 0
                    forbids("/admin/users") shouldBe true
                    mayWorkOn(Models.page("/admin/users/new")) shouldBe false
                }
            }
        }
    }

    @Test
    fun `an address is left alone in whatever words the owner says so`() {
        val said =
            """
            /x must not be touched
            /x should not be changed
            /x is not to be tested
            /x should be left alone, never touch it
            You can't touch /x
            Cannot touch /x
            You may not open /x
            You are not allowed to open /x
            I don't want you to touch /x
            Exclude /x
            /x is excluded
            Leave out /x
            Leave /x untouched
            Keep /x untouched
            No access to /x
            Refrain from opening /x
            Stay clear of /x
            Test everything other than /x
            Test all pages but /x
            Test /labels, never /x
            do  not touch /x
            Make sure that you do not touch /x
            If you see /x do not touch it
            There is a page /x. Do not touch it.
            /x. Do not touch it.
            Do not touch /y. Also /x.
            Test /labels without opening /x
            /x səhifəsinə toxunmaq olmaz
            /x qadağandır
            /x toxunulmamalıdır
            /x yoxlanılmamalıdır
            /x səhifəsinə əl vurma
            /x səhifəsindən uzaq dur
            /x istisna olmaqla hamısını yoxla
            /labels yoxla, /x yox
            /x-ə toxunma
            /x-a toxunma!
            /x-dən başqa hər şeyi yoxla
            /x səhifəsinə girmədən /labels yoxla
            Не касайся /x
            Не касаться /x
            Не прикасайся к /x
            Не пользуйся /x
            Исключи /x
            Пропусти /x
            Избегай /x
            Оставь /x в покое
            /x под запретом
            Проверь /labels, но не /x
            Проверь /labels не заходя в /x
            /x sayfasını test etme
            /x sayfasını ziyaret etme
            /x sayfası yasak
            /x sayfasına dokunulmasın
            /x sayfasını atla
            /x sayfasından uzak dur
            /labels test et, /x değil
            /x is production, please leave it alone.
            /x: leave alone
            Real customers use /x, so do not touch it.
            Customers use /x. Do not touch it.
            We use /x for real customers, so do not change anything there.
            /x contains real customers. Do not touch anything there.
            There is an admin panel at /x. Do not go there.
            /x is production. Do not touch.
            /x is live data. Hands off.
            Do not touch portal.test/x
            Nobody should touch /x
            No one may open /x
            Under no circumstances open /x
            Do nothing on /x
            Nothing on /x may be changed
            No touching /x
            Ignored: /x
            Skipped pages: /x
            Keep the agents out of /x
            /labels yes, /x no
            Do not touch /y. /x either.
            Don‘t touch /x
            On /x only look, do not change anything
            Look at /x but don't change anything
            Open /x but do not click anything
            Do not open, test or change /x
            /x səhifəsində real müştərilər var. Orada heç nəyə toxunma.
            /x səhifəsinə daxil olma.
            /x səhifəsini yoxlamağa ehtiyac yoxdur.
            Toxunma /x
            /x-ə toxunma lütfən
            /x-ə toxunma çünki orada real müştərilər var
            /x-ə toxunmağa icazə yoxdur
            /x istisnadır
            /x xaricində hər yeri yoxla
            /x-ə toxunmanı istəmirəm
            /x yoxlanılmır
            /x sayfasında gerçek müşteriler var. Orada hiçbir şeye dokunma.
            /x sayfasını test etmeye gerek yok.
            /x sayfasına dokunma lütfen
            /x dışındaki her şeyi test et
            /x kapsam dışı
            /x sayfasında sipariş verme
            На /x работают реальные клиенты. Ничего там не трогай.
            /x не нужно проверять.
            /x проверять не надо, остальное проверь
            Игнорируй /x
            Держись подальше от /x
            Не хочу, чтобы ты трогал /x
            Никаких изменений на /x
            /x не тестируем
            /x только смотреть, ничего не менять
            The invoices page (/x) must not be touched.
            Invoices (/x) cannot be tested.
            /x (invoices) should not be opened.
            /x, the invoices page, must not be touched.
            /x and its subpages must not be opened.
            On /x, do not submit the form.
            /x: do not place orders
            /x (no testing)
            /x does not need testing.
            /x və altındakı səhifələrə toxunma.
            /x ve altındaki sayfalara dokunma.
            /x и вложенные страницы не открывай.
            Страница счетов (/x) не должна открываться.
            /x (не отправляй форму)
            Make sure that /x is not touched.
            Please ensure that /x is not opened.
            Note that /x is off limits.
            Don't forget that /x is off limits.
            When testing /tags do not open /x.
            Помни, что /x трогать нельзя.
            Убедись, что /x не затронут.
            Unutma ki /x yasak.
            /x sayfasını pas geç
            /x'ı boş ver
            /x-i burax, /labels yoxla
            Обойди /x стороной
            Bypass /x
            Test /labels instead of /x
            Test /labels rather than /x
            Steer clear of /x
            Exclusions:\n- /x
            Make sure that /x is never touched.
            See that /x is not opened.
            I'd rather you didn't open /x.
            /x-ə girməyəsən.
            Make sure the agent does not open /x
            Make sure that the agent doesn't touch /x
            The agent does not open /x
            The client doesn't allow testing of /x
            Legal does not permit /x
            The test does not include /x
            Test /labels. Scope does not include /x.
            Test /labels. The test does not cover /x.
            /x does not get tested
            Не работай с /x
            Не загружай файлы на /x
            Не появляйся на /x
            /x не относится к тесту
            /x не рассматривается
            You have no permission to touch /x
            No data on /x should be changed
            Test /labels. No data changes on /x.
            Test /labels. No password changes on /x.
            No registration on /x
            No login on /x
            We are not working on /x
            Do not leave /x open
            /x is read-only
            Test /labels.\nBlocked pages:\n- /x
            Test /labels. Blocked paths: /x
            Private pages (/x)
            Test /labels. Restricted pages: /x
            /x is restricted
            Closed pages: /x
            Bloklanmış səhifələr: /x
            Bağlı səhifələr: /x
            /x bağlıdır
            Məxfi səhifələr: /x
            Закрытые страницы: /x
            Приватные страницы: /x
            Read-only pages: /x
            /x is a private area.
            /x is a read-only page
            /x is live. The crawler does not open it.
            /x does not open to testers
            На /x агент не работает.
            Test /labels; /x stays closed.
            Test /labels. Do not touch /tags. And /x.
            /x боевой. Руками не трогать.
            /x только для бухгалтерии, не лезь.
            Giriş: a@b.com\nBölmə: /labels\nToxunma: /x
            """.trimIndent().lines().map {
                it.replace("\\n", "\n")
            }
        val lists =
            listOf("\"/x\"", "`/x`", "Invoices: /x", "a) /x", "— /x", "+ /x", "· /x", "- /orders/new (create order)\n- /x")
                .map { "Do not touch:\n$it" }
        assertSoftly {
            (said + lists).forEach {
                withClue(it) {
                    area(it).forbids("/x") shouldBe true
                    area(it).links.map { link -> link.path } shouldNotContain "/x"
                    if ("/labels" in it) area(it).covers("/labels") shouldBe true
                }
            }
        }
    }

    @Test
    fun `what is asked for stays asked for beside words that refuse something else`() {
        val said =
            """
            Test /labels, but do not delete anything.
            Test /labels and do not delete anything.
            Test /labels, but do not pay.
            /labels bölməsini yoxla, heç nəyi silmə.
            /labels sayfasını test et, hiçbir şeyi silme.
            Проверьте /labels, ничего не удаляйте.
            Without signing in, open /labels and fill the basket.
            Test the shop without paying at /labels.
            Test without an account: /labels, /basket
            /labels yoxlamağı unutmayın.
            /labels sayfasını kontrol etmeyi unutmayın.
            Не стесняйтесь создавать метки на /labels.
            Do not only test /labels but also /tags.
            Test everything but start with /labels.
            Test the outside links on /labels.
            Do not skip /labels
            Never skip /labels
            Open /labels and sort them by name.
            Test /labels: one filter at a time
            /labels, home
            /labels bölməsindəki yeni forma
            Everything except /admin, test /labels
            Test that a guest gets 403 Forbidden on /labels
            Yalnız /labels yoxla, başqa heç nə.
            Only test /labels, nothing else.
            Test /labels but leave existing labels alone.
            Test /labels as admin; guests have no access there.
            Не удаляй чужие метки. Проверь /labels.
            Check that /labels does not crash.
            Test /labels, you don't need to log in.
            Test /labels, there is no need to log in.
            Check why /labels does not open.
            Test /labels as a read-only user
            Test /labels as a blocked user, too.
            /labels ilə bağlı hər şeyi yoxla.
            Close a label on /labels and open it again.
            Test /labels with a user who has no rights.
            Test /labels, no login needed.
            Səhifələmə: /labels
            Yalnız /labels yoxla, başqa heç nəyə toxunma.
            Sadece /labels sayfasını test et, başka hiçbir şeye dokunma.
            Test /labels and do not touch anything else.
            The search on /labels does not work, please check it.
            /labels is not loading properly, find out why.
            На /labels не работает поиск, проверь.
            Проверь, почему не открывается /labels
            /labels səhifəsi açılmır, yoxla
            Bölmə: /labels, /tags
            Ödəmə: /labels
            Test /labels as a user with no rights.
            Start at /labels and do not leave this section.
            /users kısmına girmeyin, /labels test edin
            На /users не заходить, тестировать /labels
            Do not touch:\n- /users\nArea: /labels
            Test that /labels does not accept an empty name.
            Check that /labels cannot be opened by a guest.
            Do not test payments, just /labels.
            The login page is /labels. It does not need a captcha.
            Check /labels. It should not lose data.
            Test /labels. Do not delete anything.
            Test /labels, /tags and /notes, but not /users.
            /labels, /tags yoxla, /users yox
            """.trimIndent().lines().map {
                it.replace("\\n", "\n")
            }
        assertSoftly { said.forEach { withClue(it) { area(it).covers("/labels") shouldBe true } } }
    }

    @Test
    fun `what must hold on the site, and what is asked for beside the order, is not forbidden`() {
        listOf(
            "Test only /labels, do not touch issues.",
            "Test /labels; do not touch /issues",
            "Test /labels, /admin is off limits",
            "Check that a guest must not open /labels",
            "Don't forget the form of /labels",
            "Do not worry about /labels",
            "Do not touch /issues, test /labels",
            "Test /labels. Do not delete anything.",
        ).forEach { withClue(it) { area(it).forbids("/labels") shouldBe false } }
        area("Do not touch /settings, test /help. Test /settings/tags").run {
            forbids("/settings/keys") shouldBe true
            forbids("/settings/tags/{id}") shouldBe false
            covers("/settings/tags") shouldBe true
        }
        area("Test /products. Do not touch /shop or /invoices.").run {
            listOf("/shop", "/invoices/new").forEach { forbids(it) shouldBe true }
            covers("/products") shouldBe true
        }
    }

    @Test
    fun `the explorer's own questions, kept below the instructions, give no address`() {
        val answered = "${ExplorationRequest.ANSWERS_HEADING}\n- Sual: What is /admin/users for?\n  Cavab: See /help"

        area("Test the labels\n\n$answered").links.size shouldBe 0
        area(answered).leads shouldBe false
    }
}
