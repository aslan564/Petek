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

import az.petek.agent.domain.ActionStatus
import az.petek.agent.domain.ActorShare
import az.petek.agent.domain.FailureReason
import az.petek.agent.testing.AgentTestData
import az.petek.agent.testing.RunFunctionFixture
import az.petek.browser.domain.AccessFacts
import az.petek.browser.domain.AlternateFact
import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.ClosedPageException
import az.petek.browser.domain.FaintText
import az.petek.browser.domain.HttpProbeResult
import az.petek.browser.domain.ImageFact
import az.petek.browser.domain.LinkFact
import az.petek.browser.domain.PageFacts
import az.petek.browser.domain.PageHealth
import az.petek.evidence.domain.StepStatus
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** `page_checks`: what a visitor sees on each page, checked by code (Faza 19), and `share: pages`. */
class PageChecksRunFunctionTest {
    private val fixture = RunFunctionFixture(AgentTestData.itEmployee, contractSite = false)
    private val browser = fixture.browser

    private fun clean(
        title: String = "Home page",
        links: List<LinkFact> = emptyList(),
    ) = PageFacts(
        title = title,
        headings = listOf("Welcome"),
        description = "What the site offers",
        language = "en",
        images = listOf(ImageFact("/logo.png", "Logo", loaded = true), ImageFact("/line.png", "", loaded = true)),
        links = links,
        missingAnchors = emptyList(),
    )

    private fun visited(): List<String> = browser.actions.filter { it.startsWith("navigate ") }.map { it.removePrefix("navigate ") }

    @Test
    fun `a page that draws its heading a moment later has one, and lists may live after the hash`() =
        runTest {
            val listed = clean(links = listOf(LinkFact("Hammer", "https://portal.test/#/product/11")))
            browser.factsInTurn += listOf(listed.copy(headings = emptyList()), listed)

            val outcome = fixture.run("page_checks", mapOf("checks" to "meta,lists", "pages" to "/", "lists" to "/>/#/product/*>2"))

            outcome.summary shouldContain "nothing wrong"
            outcome.status shouldBe ActionStatus.SUCCEEDED
        }

    @Test
    fun `a page closed to testers is passed over, the others are looked at`() =
        runTest {
            browser.factsInTurn += listOf(clean(), clean())
            browser.onAction =
                { if (it.startsWith("navigate") && "/closed" in it) throw ClosedPageException("/closed is closed to testers") }

            val outcome = fixture.run("page_checks", mapOf("checks" to "meta", "pages" to "/closed,/"))

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "nothing wrong"
        }

    @Test
    fun `an image that was only slow is looked at once more before it counts as broken`() =
        runTest {
            fun shows(loaded: Boolean) = clean().copy(images = listOf(ImageFact("/slow.png", "Slow", loaded)))
            browser.httpResponses["GET /slow.png"] = HttpProbeResult(200, "")

            browser.factsInTurn += listOf(shows(false), shows(true))
            fixture.run("page_checks", mapOf("checks" to "images")).status shouldBe ActionStatus.SUCCEEDED

            browser.factsInTurn += listOf(shows(false), shows(false))
            fixture.run("page_checks", mapOf("checks" to "images")).summary shouldContain "the image /slow.png does not load"
        }

    @Test
    fun `what a screen reader or a keyboard cannot use is told once with its pages, a raw number before it`() =
        runTest {
            browser.facts = clean()
            val snapshot = browser.snapshotProvider
            browser.snapshotProvider = { snapshot().copy(visibleText = "Balance: $8506.788016184606") }
            browser.access =
                AccessFacts(
                    unnamedFields = listOf("Sum"),
                    unnamedControls = 2,
                    nearUnnamed = listOf("Blue mug"),
                    signs = listOf("+"),
                    mouseOnly = 9,
                    firstMouseOnly = listOf("Blue mug", "Green mug"),
                    tabJump = "Send" to "Sum",
                    starred = listOf("Sum"),
                    faint = listOf(FaintText("Sold out", 1.3)),
                )

            val outcome = fixture.run("page_checks", mapOf("checks" to "formats,access", "pages" to "/,/shop"))

            outcome.failureReason shouldBe FailureReason.UNHEALTHY_PAGE
            outcome.summary shouldContain "9 problem(s): /shop shows a number nobody rounded"
            listOf(
                "has field(s) without a label a screen reader could say: 'Sum'",
                "has 2 button(s) or link(s) without a name (near 'Blue mug')",
                "has 9 part(s) only a mouse can press, the keyboard never reaches them: 'Blue mug', 'Green mug'",
                "sends the Tab key back from 'Send' to 'Sum', which stands before it",
                "marks 'Sum' as needed only by a star",
                "has button(s) called only by a sign: '+'",
                "'Sold out' (contrast 1.3, at least 4.5 is needed)",
            ).forEach { outcome.summary shouldContain it }
        }

    @Test
    fun `a clean page passes every check`() =
        runTest {
            browser.facts = clean(links = listOf(LinkFact("Shop", "https://shop.example/store")))
            browser.httpResponses["GET https://shop.example/store"] = HttpProbeResult(200, "")

            val outcome = fixture.run("page_checks")

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.summary shouldContain "nothing wrong"
        }

    @Test
    fun `missing anchors, broken images, missing alt texts, meta gaps and dead links are each reported`() =
        runTest {
            browser.facts =
                PageFacts(
                    title = "",
                    headings = listOf("One", "Two"),
                    description = null,
                    language = null,
                    images = listOf(ImageFact("/broken.png", "Broken", loaded = false), ImageFact("/photo.jpg", null, loaded = true)),
                    links =
                        listOf(
                            LinkFact("Old", "https://gone.example/page"),
                            LinkFact("Shy", "https://refuses.example/"),
                        ),
                    missingAnchors = listOf("#contact"),
                )
            browser.httpResponses["GET https://gone.example/page"] = HttpProbeResult(404, "")
            browser.httpResponses["GET https://refuses.example/"] = HttpProbeResult(403, "")

            val outcome = fixture.run("page_checks")

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.UNHEALTHY_PAGE
            outcome.summary shouldContain "links to #contact, which names no element on the page"
            outcome.summary shouldContain "the image /broken.png does not load"
            outcome.summary shouldContain "1 image(s) without alt text (/photo.jpg)"
            outcome.summary shouldContain "has no title"
            outcome.summary shouldContain "has 2 main headings (h1)"
            outcome.summary shouldNotContain "meta description"
            fixture.steps.single { it.action == "page_checks: advice" }.status shouldBe StepStatus.PASSED
            outcome.summary shouldContain "does not name its language"
            outcome.summary shouldContain "links to https://gone.example/page, which answers 404"
            outcome.summary shouldNotContain "refuses.example/, which"
            outcome.summary shouldContain "1 link(s) to sites that refuse automated visitors were not judged"
        }

    @Test
    fun `a picture the tester's own proxy keeps away is advice, one on a host nobody knows is broken`() =
        runTest {
            val far = "https://pictures.example/tea.png"
            browser.facts = clean().copy(images = listOf(ImageFact(far, "Tea", loaded = false)))
            browser.pageHealth = PageHealth.NONE.copy(keptAway = setOf(far))

            val outcome = fixture.run("page_checks", mapOf("checks" to "images", "pages" to "/"))

            withClue(outcome.summary) {
                outcome.status shouldBe ActionStatus.SUCCEEDED
                outcome.summary shouldContain "the pictures from pictures.example could not be judged"
            }

            browser.pageHealth = PageHealth.NONE
            browser.onAction = { if (it == "request GET $far") throw BrowserActionException("GET $far failed: getaddrinfo ENOTFOUND") }
            fixture.run("page_checks", mapOf("checks" to "images", "pages" to "/")).summary shouldContain "the image $far does not load"

            // The site's own host is never excused: the proxy may have stumbled once.
            val own = "https://portal.test/tea.png"
            browser.facts = clean().copy(images = listOf(ImageFact(own, "Tea", loaded = false)))
            browser.pageHealth = PageHealth.NONE.copy(keptAway = setOf(own))
            fixture.run("page_checks", mapOf("checks" to "images", "pages" to "https://portal.test/")).summary shouldContain
                "the image $own does not load"
        }

    @Test
    fun `a picture broken on every screen, and a missing heading, are told once for the page`() =
        runTest {
            browser.facts = clean().copy(headings = emptyList(), images = listOf(ImageFact("/broken.png", null, loaded = false)))

            val summary =
                fixture.run("page_checks", mapOf("checks" to "images,alt,meta", "pages" to "/a", "devices" to "phone,desktop")).summary

            withClue(summary) {
                summary shouldContain "3 problem(s)"
                summary.split("/broken.png does not load").size shouldBe 2
            }
        }

    @Test
    fun `a page without a meta description passes with advice`() =
        runTest {
            browser.facts = clean().copy(description = null)

            val outcome = fixture.run("page_checks", mapOf("checks" to "meta"))

            outcome.status shouldBe ActionStatus.SUCCEEDED
            outcome.failureReason shouldBe null
            outcome.summary shouldContain "nothing wrong"
            outcome.summary shouldContain "Advice (1): "
            outcome.summary shouldContain "has no description (meta description)"
            val advice = fixture.steps.single { it.action == "page_checks: advice" }
            advice.status shouldBe StepStatus.PASSED
            advice.detail.orEmpty() shouldContain "has no description (meta description)"
        }

    @Test
    fun `what many pages lack alike is one problem that names them, after what one page has wrong`() =
        runTest {
            browser.facts = clean().copy(headings = emptyList())
            val snapshot = browser.snapshotProvider
            browser.snapshotProvider = { snapshot().copy(visibleText = "1 items") }

            val outcome = fixture.run("page_checks", mapOf("checks" to "meta,plural", "pages" to "/a,/b,/c,/d,/e"))

            outcome.summary shouldContain "7 problem(s): /a"
            outcome.summary shouldContain "/a, /b, /c and 2 more: each has no main heading (h1)"
        }

    @Test
    fun `a missing description does not count among a failing page's problems`() =
        runTest {
            browser.facts = clean().copy(description = null, headings = emptyList())

            val outcome = fixture.run("page_checks", mapOf("checks" to "meta"))

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.UNHEALTHY_PAGE
            outcome.summary shouldContain "1 problem(s): "
            outcome.summary shouldContain "has no main heading (h1)"
            outcome.summary shouldNotContain "meta description"
        }

    @Test
    fun `language versions that answer, say their language and name the page back pass, each asked once`() =
        runTest {
            val versions =
                listOf(AlternateFact("az", "/az/about"), AlternateFact("en", "/en/about"), AlternateFact("x-default", "/en/about/"))
            browser.pageFactsByUrl["/az/about"] = clean(title = "Haqqımızda").copy(language = "az", alternates = versions)
            browser.pageFactsByUrl["/en/about"] = clean(title = "About").copy(language = "en-GB", alternates = versions)
            browser.httpResponses["GET /en/about"] = HttpProbeResult(200, "")

            val outcome = fixture.run("page_checks", mapOf("checks" to "mirrors", "pages" to "/az/about"))

            outcome.status shouldBe ActionStatus.SUCCEEDED
            browser.actions.filter { it.startsWith("request GET /en/about") } shouldBe listOf("request GET /en/about")
        }

    @Test
    fun `a version that is missing, in another language or not naming the page back is reported`() =
        runTest {
            browser.pageFactsByUrl["/az/"] =
                clean(title = "Ana səhifə").copy(
                    language = "az",
                    alternates =
                        listOf(
                            AlternateFact("en", "/en/"),
                            AlternateFact("ru", "/ru/"),
                            AlternateFact("de", "/de/"),
                            AlternateFact("fr", "https://fr.example.org/"),
                        ),
                )
            browser.pageFactsByUrl["/en/"] = clean(title = "Home").copy(language = "az", alternates = listOf(AlternateFact("az", "/az/")))
            browser.pageFactsByUrl["/ru/"] = clean(title = "Главная").copy(language = "ru")
            browser.httpResponses["GET /en/"] = HttpProbeResult(200, "")
            browser.httpResponses["GET /ru/"] = HttpProbeResult(200, "")
            browser.httpResponses["GET https://fr.example.org/"] = HttpProbeResult(200, "")

            val outcome = fixture.run("page_checks", mapOf("checks" to "mirrors", "pages" to "/az/"))

            outcome.status shouldBe ActionStatus.FAILED
            outcome.failureReason shouldBe FailureReason.UNHEALTHY_PAGE
            outcome.summary shouldContain "/az/ names /en/ as its en version, but it says it is in az"
            outcome.summary shouldContain "/ru/ does not name /az/ back among its language versions"
            outcome.summary shouldContain "/az/ names /de/ as its de version, which answers 404"
            outcome.summary shouldNotContain "fr.example.org"
            // Another site's version is only asked whether it answers; the tester never leaves the site.
            visited() shouldContainExactly listOf("/az/", "/en/", "/ru/")
        }

    @Test
    fun `a list the visitor saw passes while it shows one object and fails when it shows none`() =
        runTest {
            browser.pageFactsByUrl["/blog"] =
                clean(
                    title = "Blog",
                    links = listOf(LinkFact("Post", "https://site.test/posts/17-first-post"), LinkFact("About", "/about")),
                )
            // An archive link is no post: the explorer's own rule tells ids from words.
            browser.pageFactsByUrl["/news"] = clean(title = "News", links = listOf(LinkFact("Archive", "/news/archive")))
            val lists = "/blog>/posts/*>12,/news>/news/*>5"

            val outcome = fixture.run("page_checks", mapOf("checks" to "lists", "pages" to "/blog,/news", "lists" to lists))

            outcome.status shouldBe ActionStatus.FAILED
            outcome.summary shouldContain "/news shows no /news/* of its list (the explorer saw 5 there as a visitor)"
            outcome.summary shouldNotContain "/blog shows"
        }

    @Test
    fun `a list is looked at on the desktop only, since a phone layout may fold it away`() =
        runTest {
            browser.facts = clean(title = "News")

            val args = mapOf("checks" to "lists", "pages" to "/news", "lists" to "/news>/news/*>5", "share" to "work")
            val phone = fixture.run("page_checks", args, share = ActorShare(0, 3))
            val desktop = fixture.run("page_checks", args, share = ActorShare(2, 3))

            phone.status shouldBe ActionStatus.SUCCEEDED
            desktop.status shouldBe ActionStatus.FAILED
        }

    @Test
    fun `a wrong total is the first problem named`() =
        runTest {
            browser.pageFactsByUrl["/cart"] = clean(title = "Cart").copy(headings = emptyList())
            val snapshot = browser.snapshotProvider
            browser.snapshotProvider = { snapshot().copy(visibleText = "Tea 2 x 3 AZN\nTotal: 7 AZN") }

            val outcome = fixture.run("page_checks", mapOf("checks" to "meta,totals", "pages" to "/cart"))

            outcome.status shouldBe ActionStatus.FAILED
            outcome.summary shouldContain "2 problem(s): /cart shows \"Total: 7 AZN\", but its 1 line(s) add up to 6"
        }

    @Test
    fun `a program's word where a value belongs is a problem, and an ordinary page has none`() =
        runTest {
            browser.pageFactsByUrl["/cart"] = clean(title = "Cart")
            val snapshot = browser.snapshotProvider
            val args = mapOf("checks" to "leaks", "pages" to "/cart")
            browser.snapshotProvider = { snapshot().copy(visibleText = "Tea\nDate: 1 May") }
            fixture.run("page_checks", args).status shouldBe ActionStatus.SUCCEEDED

            browser.snapshotProvider = { snapshot().copy(visibleText = "Tea\nDate: undefined") }
            val outcome = fixture.run("page_checks", args)

            outcome.status shouldBe ActionStatus.FAILED
            outcome.summary shouldContain "/cart shows a program's word instead of a value: \"Date: undefined\""
        }

    @Test
    fun `what a page says about its list is compared with the list, and its entries are opened`() =
        runTest {
            val links = listOf("Lamp", "Door", "Desk").mapIndexed { at, name -> LinkFact(name, "https://site.test/requests/${at + 1}") }
            browser.pageFactsByUrl["/requests"] = clean(title = "Requests", links = links).copy(headings = listOf("Requests"))
            browser.pageFactsByUrl["/requests/1"] = clean(title = "One").copy(headings = listOf("Lamp"))
            browser.pageFactsByUrl["/requests/2"] = clean(title = "Two").copy(headings = listOf("Lamp"))
            val snapshot = browser.snapshotProvider
            browser.snapshotProvider = {
                val text = if (browser.url.endsWith("/requests")) "Total 4 requests, newest first" else "Lamp"
                snapshot().copy(visibleText = text)
            }

            val outcome = fixture.run("page_checks", mapOf("checks" to "counts,order,objects", "pages" to "/requests"))

            outcome.status shouldBe ActionStatus.FAILED
            outcome.summary shouldContain "3 problem(s): /requests says \"Total 4 requests\", but its list has 3"
            outcome.summary shouldContain "/requests says \"newest first\", but its list starts with the oldest"
            outcome.summary shouldContain "/requests 'Door' in its list opens 'Lamp' (/requests/2)"
        }

    @Test
    fun `two pages with the same title are named`() =
        runTest {
            browser.pageFactsByUrl["/"] = clean(title = "Home")
            browser.pageFactsByUrl["/about"] = clean(title = "Home")

            val outcome = fixture.run("page_checks", mapOf("checks" to "meta", "pages" to "/,/about"))

            outcome.summary shouldContain "/, /about share the title \"Home\""
        }

    @Test
    fun `testers sharing the pages each check their own`() =
        runTest {
            browser.facts = clean()

            fixture.run("page_checks", mapOf("checks" to "meta", "pages" to "/,/a,/b,/c,/d", "share" to "pages"), share = ActorShare(1, 2))

            visited() shouldContainExactly listOf("/a", "/c")
        }

    @Test
    fun `with more testers than pages the pages are dealt round, so every tester checks one`() =
        runTest {
            browser.facts = clean()

            fixture.run("page_checks", mapOf("checks" to "meta", "pages" to "/,/a", "share" to "pages"), share = ActorShare(2, 3))

            visited() shouldContainExactly listOf("/")
        }

    @Test
    fun `site health shares its pages the same way`() =
        runTest {
            fixture.run("site_health", mapOf("checks" to "mobile", "pages" to "/,/a,/b", "share" to "pages"), share = ActorShare(2, 3))

            visited() shouldContainExactly listOf("/b")
        }

    @Test
    fun `testers sharing the links each check every page but ask about only their links`() =
        runTest {
            browser.facts = clean(links = listOf("a", "b", "c", "d").map { LinkFact(it, "https://$it.example/") })
            listOf("a", "b", "c", "d").forEach { browser.httpResponses["GET https://$it.example/"] = HttpProbeResult(200, "") }

            fixture.run("page_checks", mapOf("checks" to "outbound", "pages" to "/,/a", "share" to "links"), share = ActorShare(1, 2))

            visited() shouldContainExactly listOf("/", "/a")
            browser.actions.filter { it.startsWith("request GET https://") } shouldContainExactly
                listOf("request GET https://b.example/", "request GET https://d.example/")
        }

    @Test
    fun `testers sharing the work each check other pages on another device, and the screen is put back`() =
        runTest {
            browser.facts = clean()

            fixture.run("page_checks", mapOf("checks" to "meta", "pages" to "/,/a", "share" to "work"), share = ActorShare(1, 3))

            // Six jobs (two pages on a phone, a tablet and a desktop): the second tester of three takes jobs 1 and 4.
            visited() shouldContainExactly listOf("/", "/a")
            browser.actions.filter { it.startsWith("resize ") } shouldContainExactly listOf("resize 768x1024", "resize 1280x720")
        }

    @Test
    fun `with more testers than jobs every tester still works, the second look without asking about links again`() =
        runTest {
            browser.facts = clean(links = listOf(LinkFact("Shop", "https://shop.example/store")))
            browser.httpResponses["GET https://shop.example/store"] = HttpProbeResult(200, "")

            val first = fixture.run("page_checks", mapOf("pages" to "/", "share" to "work", "devices" to "phone"), share = ActorShare(0, 2))
            val again = fixture.run("page_checks", mapOf("pages" to "/", "share" to "work", "devices" to "phone"), share = ActorShare(1, 2))

            first.status shouldBe ActionStatus.SUCCEEDED
            again.status shouldBe ActionStatus.SUCCEEDED
            visited() shouldContainExactly listOf("/", "/")
            browser.actions.count { it.startsWith("request GET https://") } shouldBe 1
        }

    @Test
    fun `site health measures a page at the width of its job's device`() =
        runTest {
            fixture.run("site_health", mapOf("checks" to "mobile", "pages" to "/", "share" to "work"), share = ActorShare(1, 3))

            // The fake names the measurement "viewport"; the screen changes are "resize".
            browser.actions.filter { it.startsWith("resize ") || it.startsWith("viewport ") } shouldContainExactly
                listOf("resize 768x1024", "viewport 768x1024", "resize 1280x720")
        }

    @Test
    fun `an unknown way of sharing is refused before anything is opened`() =
        runTest {
            val outcome = fixture.run("page_checks", mapOf("share" to "checks"))

            outcome.failureReason shouldBe FailureReason.MISSING_PREREQUISITE
            visited() shouldBe emptyList()
        }

    @Test
    fun `a next page that shows the same entries again is told, and one that goes on is not`() =
        runTest {
            fun links(vararg ids: Int) =
                ids.map { LinkFact("Request $it", "https://site.test/requests/$it") } +
                    LinkFact("Next", "https://site.test/requests?page=2")
            browser.pageFactsByUrl["/requests"] = clean(title = "Requests", links = links(1, 2, 3))
            browser.pageFactsByUrl["https://site.test/requests?page=2"] = clean(title = "Requests", links = links(4, 5, 6))
            val args = mapOf("checks" to "next", "pages" to "/requests")

            fixture.run("page_checks", args).status shouldBe ActionStatus.SUCCEEDED

            browser.pageFactsByUrl["https://site.test/requests?page=2"] = clean(title = "Requests", links = links(1, 2, 3))
            fixture.run("page_checks", args).summary shouldContain "/requests has a next page (?page=2) that shows the same 3 entries"
        }

    @Test
    fun `an object's own page is opened through the list that shows it, and a covered button on it is told`() =
        runTest {
            val events = listOf(1, 2).map { LinkFact("Event $it", "https://site.test/events/$it") }
            browser.pageFactsByUrl["/"] = clean(title = "Events", links = events)
            browser.pageFactsByUrl["/events/1"] = clean(title = "Event 1").copy(coveredButtons = listOf("Sign up"))
            val args = mapOf("checks" to "mobile", "pages" to "/,/>/events/*,/>/news/*")

            val outcome = fixture.run("site_health", args)

            outcome.summary shouldBe
                "1 problem(s): /events/*: the button 'Sign up' lies under something else on a 375px screen and cannot be pressed"
            visited() shouldContainExactly listOf("/", "/", "/events/1", "/", "/", "/events/1")
        }

    private fun listed(vararg names: String) =
        clean(title = "Requests", links = names.mapIndexed { at, name -> LinkFact(name, "https://site.test/requests/${at + 1}") })

    @Test
    fun `an entry whose page does not open is noted, and the others are still looked at`() =
        runTest {
            browser.pageFactsByUrl["/requests"] = listed("Lamp", "Door", "Desk")
            browser.pageFactsByUrl["/requests/3"] = clean(title = "Three").copy(headings = listOf("Lamp"))
            browser.pageFactsByUrl["/other"] = clean(title = "")
            browser.failOn = { it == "navigate /requests/1" }
            browser.onAction = { if (it == "navigate /requests/2") throw ClosedPageException("/requests/2 is closed to testers") }

            val outcome = fixture.run("page_checks", mapOf("checks" to "objects,meta", "pages" to "/requests,/other"))

            outcome.failureReason shouldBe FailureReason.UNHEALTHY_PAGE
            outcome.summary shouldContain "'Desk' in its list opens 'Lamp' (/requests/3)"
            outcome.summary shouldContain "/other has no title"
            fixture.steps.count { it.status == StepStatus.SKIPPED && it.action.startsWith("page_checks: open /requests/") } shouldBe 2
        }

    @Test
    fun `a next page that does not open says nothing about the list`() =
        runTest {
            val links = listed("Lamp", "Door", "Desk").links + LinkFact("Next", "https://site.test/requests?page=2")
            browser.pageFactsByUrl["https://site.test/requests"] = clean(title = "Requests", links = links)
            browser.failOn = { it == "navigate https://site.test/requests?page=2" }

            val outcome = fixture.run("page_checks", mapOf("checks" to "next", "pages" to "https://site.test/requests"))

            outcome.status shouldBe ActionStatus.SUCCEEDED
        }

    @Test
    fun `a bot check in front of a link, a version or an image is no answer of theirs`() =
        runTest {
            val check = HttpProbeResult(403, "<html><title>Just a moment...</title><body>Verify you are human</body></html>")
            browser.pageFactsByUrl["/"] =
                clean(links = listOf(LinkFact("Shop", "https://shop.example/store"))).copy(
                    images = listOf(ImageFact("/photo.png", "Photo", loaded = false)),
                    alternates = listOf(AlternateFact("ru", "/ru/"), AlternateFact("de", "https://de.example.org/")),
                )
            browser.pageFactsByUrl["/ru/"] = clean(title = "Дом").copy(language = "ru", alternates = listOf(AlternateFact("en", "/")))
            for (url in listOf("https://shop.example/store", "/ru/", "https://de.example.org/", "/photo.png")) {
                browser.httpResponses["GET $url"] = if ("shop" in url) check.copy(status = 404) else check
            }

            val outcome = fixture.run("page_checks", mapOf("checks" to "outbound,mirrors,images", "pages" to "/"))

            outcome.summary shouldContain "nothing wrong"
            outcome.summary shouldContain "1 link(s) to sites that refuse automated visitors were not judged"
        }
}
