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

package az.petek.browser.infrastructure

import az.petek.browser.domain.BrowserActionException
import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.domain.BrowserSession
import az.petek.browser.domain.BrowserSessionFactory
import az.petek.browser.domain.BrowserTopology
import az.petek.browser.domain.DialogType
import az.petek.browser.domain.DownloadedFile
import az.petek.browser.domain.LookArea
import az.petek.browser.domain.LookAreaReason
import az.petek.browser.domain.LookRequest
import az.petek.browser.domain.LookSelector
import az.petek.browser.domain.LookShotKind
import az.petek.browser.domain.PageAnchor
import az.petek.browser.domain.PageAnswer
import az.petek.browser.domain.PageSnapshot
import az.petek.browser.domain.RealtimeTransport
import az.petek.browser.domain.RunText
import az.petek.browser.domain.SessionOptions
import az.petek.browser.domain.TextWatch
import az.petek.browser.domain.Viewport
import az.petek.core.time.HarnessTimestamp
import az.petek.core.time.SystemHarnessClock
import com.microsoft.playwright.options.ScreenshotScale
import com.microsoft.playwright.options.ScreenshotType
import io.kotest.assertions.nondeterministic.eventually
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.longs.shouldBeGreaterThanOrEqual
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.net.ServerSocket
import java.net.URI
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.io.path.exists
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/** Real Chromium through one shared browser server; pages come from [TestSite]. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PlaywrightBrowserSessionTest {
    private val clock = SystemHarnessClock()
    private val site = TestSite()
    private val engine = PlaywrightBrowserEngine(clock)
    private lateinit var sessions: BrowserSessionFactory

    @BeforeAll
    fun startEngine() =
        runBlocking<Unit> {
            sessions = engine.start(BrowserEngineConfig(topology = BrowserTopology.SHARED_SERVER))
        }

    @AfterAll
    fun stopEngine() {
        runBlocking { engine.stop() }
        site.close()
    }

    private fun withSession(
        defaultTimeout: Duration = 5.seconds,
        block: suspend (BrowserSession) -> Unit,
    ) = runBlocking<Unit> {
        val session = sessions.open(SessionOptions("tester", site.baseUrl, defaultTimeout = defaultTimeout))
        try {
            block(session)
        } finally {
            session.close()
        }
    }

    @Test
    fun `a production host is never opened nor written to, whatever a page does`() =
        runBlocking<Unit> {
            // The same local site under the name localhost plays a production host next to the staging on 127.0.0.1.
            val production = "http://localhost:${site.baseUrl.port}"
            val control = sessions.open(SessionOptions("control", site.baseUrl, defaultTimeout = 5.seconds))
            val guarded =
                sessions.open(SessionOptions("tester", site.baseUrl, defaultTimeout = 5.seconds, blockedHosts = setOf("LOCALHOST")))
            try {
                // Without the guard the address opens and the write arrives: the guard below is what stops them.
                val homes = site.homeRequests.get()
                control.navigate("$production/")
                site.homeRequests.get() shouldBe homes + 1
                control.navigate("/write-elsewhere?to=$production/api/write")
                control.waitForText("sent", 5.seconds).found shouldBe true
                site.writes.get() shouldBe 1

                // The tab stays where it was (a blank page here): the production page is never asked for.
                runCatching { guarded.navigate("$production/") }
                site.homeRequests.get() shouldBe homes + 1
                guarded.currentUrl() shouldNotContain "localhost"
                guarded.navigate("/write-elsewhere?to=$production/api/write")
                guarded.waitForText("blocked", 5.seconds).found shouldBe true
                site.writes.get() shouldBe 1
                guarded.navigate("/")
                site.homeRequests.get() shouldBe homes + 2
            } finally {
                control.close()
                guarded.close()
            }
        }

    @Test
    fun `snapshot numbers the visible interactive elements in DOM order with their accessible names`() =
        withSession { session ->
            session.navigate("/form")
            val snapshot = session.snapshot()

            snapshot.title shouldBe "Forma"
            snapshot.url shouldBe "${site.baseUrl}/form"
            snapshot.elements.map { Triple(it.ref, it.role, it.name) } shouldContainExactly
                listOf(
                    Triple(1, "textbox", "Ad"),
                    Triple(2, "textbox", "E-poçt"),
                    Triple(3, "textbox", "Şifrə"),
                    Triple(4, "combobox", "Şöbə"),
                    Triple(5, "textbox", "Qeyd"),
                    Triple(6, "checkbox", "Razıyam"),
                    Triple(7, "button", "Göndər"),
                    Triple(8, "button", "Deaktiv"),
                    Triple(9, "button", "Menyu"),
                    Triple(10, "link", "Profil"),
                )
            snapshot.elements[0].testId shouldBe "name-input"
            snapshot.elements[6].testId shouldBe "submit"
            snapshot.elements[7].enabled shouldBe false
            snapshot.elements[3].value shouldBe "—"
            snapshot.elements[5].value shouldBe "unchecked"
            snapshot.visibleText shouldContain "Qeydiyyat"
            snapshot.visibleText shouldNotContain "Gizli mətn"
            snapshot.render() shouldContain "[7] button \"Göndər\" (testid=submit)"
        }

    @Test
    fun `a name comes from the element's own text before its title, and a title that is not the name is its description`() =
        withSession { session ->
            session.navigate("/names")
            val elements = session.snapshot().elements

            elements.map { Triple(it.role, it.name, it.description) } shouldContainExactly
                listOf(
                    Triple("button", "Sinxronlaşdır", "Planları mağazadan çək"),
                    Triple("button", "Bağla", null),
                    Triple("link", "Profil", "Profilə keç"),
                    Triple("textbox", "Axtarış", null),
                    Triple("button", "Etiket", null),
                    Triple("button", "Saxla", "Dəyişiklikləri yazır"),
                    Triple("combobox", "Rol", null),
                    Triple("button", "Sonuncu", null),
                )
            elements.map { it.section } shouldContainExactly
                listOf("Sinxron", "Sinxron", "Sinxron", "Sinxron", "Sinxron", "Sinxron", "İcazələr", "İcazələr")
            session.snapshot().render() shouldContain
                "[1] button \"Sinxronlaşdır\" (description: \"Planları mağazadan çək\")"
        }

    @Test
    fun `snapshot tags elements with their refs and reassigns them on every snapshot`() =
        withSession { session ->
            session.navigate("/dynamic")
            session.snapshot().elements.map { it.name } shouldContainExactly listOf("Əlavə et")
            session.readAttribute("#add", PlaywrightBrowserSession.REF_ATTRIBUTE) shouldBe "1"

            session.click(1)
            val after = session.snapshot()

            after.elements.map { it.ref to it.name } shouldContainExactly listOf(1 to "Yeni", 2 to "Əlavə et")
            session.readAttribute("#add", PlaywrightBrowserSession.REF_ATTRIBUTE) shouldBe "2"
            session.count("[${PlaywrightBrowserSession.REF_ATTRIBUTE}]") shouldBe 2
        }

    @Test
    fun `password values never leave the adapter`() =
        withSession { session ->
            session.navigate("/secret")
            session.fillSelector("#current", "typed-secret-42")
            session.fillSelector("#new", "brand-new-secret-7")

            val snapshot = session.snapshot()
            snapshot.elements.map { it.value } shouldContainExactly listOf("******", "******", "******", null)
            val everything =
                listOf(snapshot.render(), snapshot.visibleText, session.domSnapshot(), session.accessibilitySnapshot())
                    .joinToString("\n")
            everything shouldNotContain "typed-secret-42"
            everything shouldNotContain "brand-new-secret-7"
            everything shouldNotContain "server-rendered-secret"
            session.accessibilitySnapshot() shouldContain "textbox \"Şifrə\": ******"
        }

    @Test
    fun `a typed password stays masked after the page reveals or echoes it`() =
        withSession { session ->
            session.navigate("/secret")
            session.fillSelector("#current", "typed-secret-42")
            session.clickSelector("#reveal")

            val snapshot = session.snapshot()

            snapshot.elements.single { it.name == "Şifrə" }.value shouldBe "******"
            snapshot.visibleText shouldContain "Daxil etdiyiniz şifrə: ******"
            val everything =
                listOf(snapshot.render(), session.domSnapshot(), session.accessibilitySnapshot(), session.readText("#echo"))
                    .joinToString("\n")
            everything shouldNotContain "typed-secret-42"
        }

    @Test
    fun `a typed password submitted in the address is masked in the URL`() =
        withSession { session ->
            session.navigate("/secret")
            val password =
                session
                    .snapshot()
                    .elements
                    .single { it.name == "Şifrə" }
                    .ref

            session.fill(password, "typed-secret-42", submit = true)

            session.waitForText("Forma göndərildi", 3.seconds).found shouldBe true
            session.currentUrl() shouldBe "${site.baseUrl}/secret?password=******"
            session.snapshot().url shouldBe "${site.baseUrl}/secret?password=******"
        }

    @Test
    fun `text typed into ordinary fields is shown as it is`() =
        withSession { session ->
            session.navigate("/form")
            session.snapshot()
            session.fill(1, "Aysel")

            session.snapshot().elements[0].value shouldBe "Aysel"
            session.domSnapshot() shouldContain "Qeydiyyat"
        }

    @Test
    fun `a short password is masked in the accessibility snapshot without touching other text`() =
        withSession { session ->
            session.navigate("/secret")
            session.fillSelector("#current", "ş")

            val aria = session.accessibilitySnapshot()

            aria shouldContain "textbox \"Şifrə\": ******"
            aria shouldContain "Köhnə şifrə"
        }

    @Test
    fun `an empty password field is reported as empty rather than masked`() =
        withSession { session ->
            session.navigate("/form")
            session.snapshot().elements[2].value shouldBe ""
        }

    @Test
    fun `click fill and select by ref drive the page`() =
        withSession { session ->
            session.navigate("/form")
            session.snapshot()

            session.fill(1, "Aysel")
            session.select(4, "Satış")
            session.click(6)
            session.click(7)

            session.readText("#result") shouldBe "Göndərildi: Aysel / sales"
            val snapshot = session.snapshot()
            snapshot.elements[0].value shouldBe "Aysel"
            snapshot.elements[3].value shouldBe "Satış"
            snapshot.elements[5].value shouldBe "checked"
        }

    @Test
    fun `fill with submit presses Enter`() =
        withSession { session ->
            session.navigate("/form")
            session.snapshot()

            session.fill(1, "Rəşad", submit = true)

            session.waitForText("Göndərildi: Rəşad", 2.seconds).found shouldBe true
        }

    @Test
    fun `select matches the option label first and then the option value`() =
        withSession { session ->
            session.navigate("/form")
            session.snapshot()

            session.select(4, "mkt")
            session.snapshot().elements[3].value shouldBe "Marketinq"

            session.select(4, "satış")
            session.snapshot().elements[3].value shouldBe "Satış"
        }

    @Test
    fun `selecting an unknown option lists the options that exist`() =
        withSession { session ->
            session.navigate("/form")
            session.snapshot()

            val failure = shouldThrow<BrowserActionException> { session.select(4, "Maliyyə") }

            failure.message shouldContain "option \"Maliyyə\" not found"
            failure.message shouldContain "\"Marketinq\""
        }

    @Test
    fun `an unknown option lists the options containing it first, so a long list still shows the likely ones`() =
        withSession { session ->
            session.navigate("/form")
            session.snapshot()

            val failure = shouldThrow<BrowserActionException> { session.select(4, "atı") }

            failure.message shouldBe
                "option \"atı\" not found; available options, those containing it first: \"Satış\", \"—\", \"Marketinq\""
        }

    @Test
    fun `an option starting with a capital İ is found however the caller wrote its case, or lost its first letter`() =
        withSession { session ->
            session.navigate("/names")
            session.snapshot()

            mapOf(
                "işə qəbul mütəxəssisi" to "İşə Qəbul Mütəxəssisi",
                "İT DƏSTƏK" to "İT Dəstək",
                "şə qəbul mütəxəssisi" to "İşə Qəbul Mütəxəssisi",
                "t dəstək" to "İT Dəstək",
                "auditor" to "Auditor (müşahidəçi)",
                "müşahidəçi" to "Auditor (müşahidəçi)",
            ).forEach { (wanted, chosen) ->
                withClue(wanted) {
                    session.select(7, wanted) shouldBe chosen
                    session.snapshot().elements[6].value shouldBe chosen
                }
            }
        }

    @Test
    fun `waiting for a text finds a capital İ written in lower case`() =
        withSession { session ->
            session.navigate("/names")

            session.waitForText("icazələr", 1.seconds).found shouldBe true
            session.isTextVisible("İCAZƏLƏR") shouldBe true
        }

    @Test
    fun `an exact text is not found inside a longer word`() =
        withSession { session ->
            session.navigate("/rows")

            // The testers' P13: "Ad boş ola bilməz" was "seen" in the message about another field.
            session.isTextVisible("ad boş ola bilməz") shouldBe true
            session.isTextVisible("ad boş ola bilməz", exact = true) shouldBe false
            session.waitForText("Ad boş ola bilməz", 200.milliseconds, exact = true).found shouldBe false
            session.isTextVisible("boş ola bilmə", exact = true) shouldBe false
            session.watchText("exact", "Ad boş", exact = true) shouldBe TextWatch.NotYet
            session.watchText("part", "Ad boş") shouldBe TextWatch.WasThere

            session.waitForText("SOYAD boş ola bilməz", 1.seconds, exact = true).found shouldBe true
            session.isTextVisible("Profil", exact = true) shouldBe true
            session.isTextVisible("(Profil)", exact = true) shouldBe false
        }

    @Test
    fun `a row that only the page's script makes clickable is listed and can be clicked`() =
        withSession { session ->
            session.navigate("/rows")

            val snapshot = session.snapshot()

            snapshot.elements.map { it.role to it.name } shouldContainExactly
                listOf(
                    "clickable" to "Leyla Əliyeva Satış Sil",
                    "button" to "Sil",
                    "clickable" to "Rəşad Quliyev Maliyyə",
                    "link" to "Profil",
                    "button" to "Yeni işçi",
                    "checkbox" to "Yalnız aktivlər",
                )
            session.click(3)
            session.waitForText("Açıldı: Rəşad Quliyev", 2.seconds).found shouldBe true
        }

    @Test
    fun `clickable rows leave room for the page's own controls`() =
        withSession { session ->
            session.navigate("/many-rows")

            val snapshot = session.snapshot()

            snapshot.elements.size shouldBe 3000
            snapshot.unlisted shouldBe 201
            snapshot.elements.last().name shouldBe "Növbəti səhifə"
            snapshot.render() shouldContain "[3000] button \"Növbəti səhifə\""
        }

    @Test
    fun `a part of a label that fits more than one option is not guessed`() =
        withSession { session ->
            session.navigate("/names")
            session.snapshot()

            val failure = shouldThrow<BrowserActionException> { session.select(7, "insan resursları") }

            failure.message shouldContain "option \"insan resursları\" not found"
            failure.message shouldContain "those containing it first: \"İnsan Resursları Analitiki\", \"İnsan Resursları Bölməsi\""
        }

    @Test
    fun `another option that only holds the wanted words is not chosen in its place`() =
        withSession { session ->
            session.navigate("/names")
            session.snapshot()

            mapOf("Menecer" to "Ofis Meneceri", "Sınaq arxiv" to "Sınaq arxiv alt", "ofis" to "Ofis Meneceri").forEach { (wanted, near) ->
                withClue(wanted) {
                    val failure = shouldThrow<BrowserActionException> { session.select(7, wanted) }

                    failure.message shouldContain "option \"$wanted\" not found"
                    failure.message shouldContain "those containing it first: \"$near\""
                    session.snapshot().elements[6].value shouldBe "—"
                }
            }
        }

    @Test
    fun `a ref that is not on the page asks for a new snapshot`() =
        withSession { session ->
            session.navigate("/form")
            session.snapshot()
            session.navigate("/dynamic")

            val failure = shouldThrow<BrowserActionException> { session.click(7) }

            failure.message shouldBe "element 7 not found, take a new snapshot"
        }

    @Test
    fun `selector functions read and drive the page`() =
        withSession { session ->
            session.navigate("/form")

            session.fillSelector("[data-testid=name-input]", "Nigar")
            session.selectSelector("#dept", "Marketinq")
            session.clickSelector("[data-testid=submit]")

            session.readText("#result") shouldBe "Göndərildi: Nigar / mkt"
            session.readAttribute("[data-testid=profile-link]", "href") shouldBe "/me"
            session.readText("#missing").shouldBeNull()
            session.readAttribute("#missing", "href").shouldBeNull()
            session.count("button") shouldBe 3
            session.isSelectorVisible("[data-testid=submit]") shouldBe true
            session.isSelectorVisible("button[style]") shouldBe false
            session.isTextVisible("Qeydiyyat") shouldBe true
            session.isTextVisible("Gizli mətn") shouldBe false
        }

    @Test
    fun `clicking by selector follows links and navigate resolves paths against the base URL`() =
        withSession { session ->
            session.navigate("/form")
            session.clickSelector("text=Profil")

            session.waitForSelector("#greeting", 2.seconds).found shouldBe true
            session.currentUrl() shouldBe "${site.baseUrl}/me"
        }

    @Test
    fun `a snapshot right after a click that navigates does not fail`() =
        withSession { session ->
            session.navigate("/form")
            session.snapshot()

            session.click(10)
            session.snapshot()

            session.waitForSelector("#greeting", 3.seconds).found shouldBe true
            session.snapshot().title shouldBe "Profil"
        }

    @Test
    fun `waitForText returns at once when the text is already visible`() =
        withSession { session ->
            session.navigate("/form")
            val before = clock.now()

            val outcome = session.waitForText("Qeydiyyat", 5.seconds)

            outcome.found shouldBe true
            val observedAt = outcome.observedAt.shouldNotBeNull()
            before.elapsedUntil(observedAt) shouldBeLessThan 2.seconds
        }

    @Test
    fun `waitForText observes the moment the slow page shows its text`() =
        withSession { session ->
            val t0 = clock.now()
            session.navigate("/slow")

            val outcome = session.waitForText("Hazırdır", 5.seconds)

            outcome.found shouldBe true
            val observedAt = outcome.observedAt.shouldNotBeNull()
            val latency = t0.elapsedUntil(observedAt)
            latency shouldBeGreaterThanOrEqualTo 1.seconds
            latency shouldBeLessThan 4.seconds
            // The page stamped the moment it showed the text; the harness saw it within one probe interval or so.
            val shownAtEpochMillis = session.readAttribute("#ready", "data-shown-at").shouldNotBeNull().toDouble()
            val lagMillis = observedAt.wall.toEpochMilli() - shownAtEpochMillis
            lagMillis shouldBeGreaterThanOrEqualTo -50.0
            lagMillis shouldBeLessThan 300.0
        }

    @Test
    fun `waitForText gives up after the timeout without throwing`() =
        withSession { session ->
            session.navigate("/form")
            val before = clock.now()

            val outcome = session.waitForText("Gizli mətn", 400.milliseconds)

            outcome.found shouldBe false
            outcome.observedAt.shouldBeNull()
            before.elapsedUntil(clock.now()) shouldBeGreaterThanOrEqualTo 400.milliseconds
        }

    @Test
    fun `waitForSelector reports found and timeout and a zero timeout only checks once`() =
        withSession { session ->
            session.navigate("/slow")

            session.waitForSelector("#ready", 0.seconds).found shouldBe false
            session.waitForSelector("#ready", 3.seconds).found shouldBe true
            session.waitForSelector("#never", 200.milliseconds).found shouldBe false
            session.waitForText("Hazırdır", 0.seconds).found shouldBe true
        }

    @Test
    fun `waits work on a page whose content security policy forbids eval`() =
        withSession { session ->
            session.navigate("/csp")

            session.waitForText("Salam", 2.seconds).found shouldBe true
            session.waitForText("Gec mətn", 3.seconds).found shouldBe true
            session.waitForSelector("#late", 1.seconds).found shouldBe true
            session.waitForText("heç vaxt", 200.milliseconds).found shouldBe false
            session.isTextVisible("Gec mətn") shouldBe true
            session.snapshot().visibleText shouldContain "Gec mətn"
        }

    @Test
    fun `text inside an open shadow root is seen like any other text`() =
        withSession { session ->
            session.navigate("/shadow")

            session.waitForText("Kölgədə bildiriş", 3.seconds).found shouldBe true
            session.isTextVisible("Kölgədə bildiriş") shouldBe true
            session.waitForSelector(".toast", 1.seconds).found shouldBe true
            session.isTextVisible("Gizli kölgə") shouldBe false
            session.isTextVisible("color: teal") shouldBe false
            val snapshot = session.snapshot()
            snapshot.elements.map { it.name } shouldContainExactly listOf("Bağla")
            snapshot.visibleText shouldBe "Adi mətn\nKölgədə bildiriş\nBağla"
        }

    @Test
    fun `a text watch times the moment the text appears without being asked`() =
        withSession { session ->
            for ((path, text, stamp) in LATE_TEXTS) {
                session.navigate(path)
                session.watchText("late", text) shouldBe TextWatch.NotYet

                delay(1_500.milliseconds)
                val seen = session.stopTextWatch("late").shouldBeInstanceOf<TextWatch.Seen>()

                // The page stamped the moment it showed the text; the watch saw it within one check or so, without a call.
                val shownAtEpochMillis = session.readAttribute(stamp, "data-shown-at").shouldNotBeNull().toDouble()
                val lagMillis = seen.at.wall.toEpochMilli() - shownAtEpochMillis
                withClue(path) {
                    lagMillis shouldBeGreaterThanOrEqualTo -30.0
                    lagMillis shouldBeLessThan 150.0
                }
            }
        }

    @Test
    fun `a text that is visible when the watch starts was there already`() =
        withSession { session ->
            session.navigate("/form")

            session.watchText("old", "Qeydiyyat") shouldBe TextWatch.WasThere
            session.stopTextWatch("old") shouldBe TextWatch.WasThere
        }

    @Test
    fun `a watch that has not seen its text says so and ends when read`() =
        withSession { session ->
            session.navigate("/form")

            session.watchText("none", "Gizli mətn") shouldBe TextWatch.NotYet
            session.stopTextWatch("none") shouldBe TextWatch.NotYet
            session.stopTextWatch("none") shouldBe TextWatch.Lost
            session.stopTextWatch("never-started") shouldBe TextWatch.Lost
        }

    @Test
    fun `a watch ends with the page it lived in`() =
        withSession { session ->
            session.navigate("/slow")
            session.watchText("gone", "Hazırdır") shouldBe TextWatch.NotYet

            session.navigate("/form")

            session.stopTextWatch("gone") shouldBe TextWatch.Lost
        }

    @Test
    fun `a caller cancelled during a long wait is released at once and the session keeps working`() =
        withSession { session ->
            session.navigate("/form")

            val took =
                measureTime {
                    shouldThrow<TimeoutCancellationException> {
                        withTimeout(300.milliseconds) { session.waitForText("heç vaxt görünməyəcək", 2.seconds) }
                    }
                }

            took shouldBeLessThan 1.seconds
            session.isTextVisible("Qeydiyyat") shouldBe true
        }

    @Test
    fun `an unbounded wait still waits instead of timing out at once`() =
        withSession { session ->
            session.navigate("/slow")

            session.waitForText("Hazırdır", Duration.INFINITE).found shouldBe true
            session.waitForSelector("#ready", Duration.INFINITE).found shouldBe true
        }

    @Test
    fun `two sessions have separate cookies and local storage`() =
        runBlocking<Unit> {
            val ali = sessions.open(SessionOptions("ali", site.baseUrl))
            val vali = sessions.open(SessionOptions("vali", site.baseUrl))
            val guest = sessions.open(SessionOptions("guest", site.baseUrl))
            try {
                login(ali, "ali")
                login(vali, "vali")
                guest.navigate("/me")

                ali.readText("#greeting") shouldBe "Salam, ali"
                ali.readText("#local") shouldBe "local=ali"
                vali.readText("#greeting") shouldBe "Salam, vali"
                vali.readText("#local") shouldBe "local=vali"
                guest.readText("#greeting") shouldBe "Anonim"
                guest.readText("#local") shouldBe "local=-"
            } finally {
                listOf(ali, vali, guest).forEach { it.close() }
            }
        }

    @Test
    fun `a saved storage state logs a new session in`(
        @TempDir dir: Path,
    ) = runBlocking<Unit> {
        val state = dir.resolve("states/nested/ali.json")
        val first = sessions.open(SessionOptions("first", site.baseUrl))
        try {
            login(first, "ali")
            first.saveStorageState(state)
        } finally {
            first.close()
        }
        state.exists() shouldBe true

        val second = sessions.open(SessionOptions("second", site.baseUrl, storageState = state))
        try {
            second.navigate("/me")
            second.readText("#greeting") shouldBe "Salam, ali"
            second.readText("#local") shouldBe "local=ali"
        } finally {
            second.close()
        }
    }

    @Test
    fun `a saved storage state brings a tab's sessionStorage back once, without asking the site`(
        @TempDir dir: Path,
    ) = runBlocking<Unit> {
        val state = dir.resolve("spa.json")
        val first = sessions.open(SessionOptions("first", site.baseUrl))
        try {
            first.navigate("/session-login?user=ali")
            first.waitForText("Yadda saxlandı", 3.seconds).found shouldBe true
            first.saveStorageState(state)
        } finally {
            first.close()
        }
        val origin = LocalStorageSeed.originOf(site.baseUrl)
        SessionStorageState.read(state) shouldBe mapOf(origin to listOf(listOf("user", "ali")))
        val home = site.homeRequests.get()

        val second = sessions.open(SessionOptions("second", site.baseUrl, storageState = state))
        try {
            second.navigate("/session-me")
            second.readText("#who") shouldBe "Salam, ali"
            second.clickSelector("#logout")
            second.waitForText("Anonim", 3.seconds).found shouldBe true
            second.navigate("/session-me")
            second.readText("#who") shouldBe "Anonim"
        } finally {
            second.close()
        }
        site.homeRequests.get() shouldBe home
    }

    @Test
    fun `a missing storage state file is reported before anything is started`(
        @TempDir dir: Path,
    ) = runBlocking<Unit> {
        val failure =
            shouldThrow<BrowserActionException> {
                sessions.open(SessionOptions("lost", site.baseUrl, storageState = dir.resolve("absent.json")))
            }

        failure.message shouldContain "absent.json does not exist"
    }

    @Test
    fun `the page's health, links, width and history are read from the browser itself`() =
        withSession { session ->
            val since = clock.now()
            session.navigate("/form")
            session.navigate("/health")
            session.waitForText("Geniş", 3.seconds).found shouldBe true
            withTimeout(5.seconds) {
                while (session.health(since, Duration.INFINITE).failedRequests.isEmpty()) delay(50)
            }

            val health = session.health(since, Duration.ZERO)

            health.consoleErrors shouldContain "Pətək sınağı"
            health.failedRequests shouldContain "GET /api/broken -> 500"
            health.slowResponses.map { it.path } shouldContain "/health"
            session.links() shouldBe listOf("/me", "/missing?x=1")
            (session.horizontalOverflow(375, 812) ?: 0) shouldBeGreaterThan 1000
            session.goBack() shouldBe true
            session.currentUrl() shouldEndWith "/form"
        }

    @Test
    fun `the answer to the page itself is told from its requests, and a link or a form from an address the session opened`() =
        withSession { session ->
            suspend fun lastPage(since: HarnessTimestamp) = session.health(since, Duration.INFINITE).lastPage
            val start = clock.now()
            lastPage(start) shouldBe null

            session.navigate("/password")
            lastPage(start) shouldBe PageAnswer("GET", "/password", 200, byAddress = true)

            session.clickSelector("button")
            lastPage(start) shouldBe PageAnswer("POST", "/password", 403, byAddress = false)
            session.snapshot().let { it.elements.size to it.visibleText } shouldBe (0 to "")

            session.navigate("/password")
            session.clickSelector("a")
            lastPage(start) shouldBe PageAnswer("GET", "/api/broken", 500, byAddress = false)
            session.navigate("/missing")
            lastPage(start) shouldBe PageAnswer("GET", "/missing", 404, byAddress = true)
        }

    @Test
    fun `a thing saved twice is two rows of one list that say the same but for their numbers`() =
        withSession { session ->
            suspend fun rows(query: String) = checkNotNull(session.also { it.navigate("/saved?$query") }.rowsWith("Leyla-7"))

            rows("rows=%2312 Leyla-7;%2313 Leyla-7;%2314 Rauf").let { listOf(it.rows, it.alike) } shouldBe listOf(2, 2)
            rows("rows=%2312 Leyla-7 tea;%2313 Leyla-7 milk").let { listOf(it.rows, it.alike) } shouldBe listOf(2, 1)
            rows("rows=Leyla-7;Rauf&link=/orders/12").links.map { it.substringAfterLast("/orders/") } shouldBe listOf("12")
            // The same thing in two lists (the newest, and all) is one thing.
            rows("rows=%2312 Leyla-7&other=%2312 Leyla-7").let { listOf(it.rows, it.alike) } shouldBe listOf(2, 1)
            rows("other=%2312 Leyla-7;%2313 Leyla-7").let { listOf(it.rows, it.alike) } shouldBe listOf(2, 2)
            rows("rows=Rauf").rows shouldBe 0
        }

    @Test
    fun `a message is no row, and the view and the pager of a list are read`() =
        withSession { session ->
            session.navigate("/saved?toast=Leyla-7 saved&next")

            val rows = checkNotNull(session.rowsWith("leyla-7"))

            rows.rows shouldBe 0
            rows.partial shouldBe true
            rows.view shouldBe "orders (#)"
        }

    @Test
    fun `fields whose ids change at every opening are found on the page opened again`() =
        withSession { session ->
            session.navigate("/made-up-ids")
            val fields = checkNotNull(session.formFields("#go"))
            session.navigate("/made-up-ids")
            fields.forEach { session.fillSelector(it.selector, it.label) }
            fields.map { session.fieldValue(it.selector) } shouldContainExactly listOf("E-mail", "Note")
        }

    @Test
    fun `going to the address with a hash the page stands on loads it anew`() =
        withSession { session ->
            session.navigate("/order-form#send")
            session.fillSelector("textarea", "left from before")
            session.navigate("/order-form#send")
            session.fieldValue("textarea") shouldBe ""
        }

    @Test
    fun `a page that answered a form is opened again without sending the form once more`() =
        withSession { session ->
            for (again in listOf<suspend () -> Unit>({ session.navigate("/letters#new") }, { session.reload() })) {
                val before = site.letters.get()
                session.navigate("/letter")
                session.clickSelector("#send")
                session.waitForText("Sent", 5.seconds).found shouldBe true
                again()
                session.waitForText("Letters", 5.seconds).found shouldBe true
                site.letters.get() shouldBe before + 1
            }
        }

    @Test
    fun `reloading opens the same address again`() =
        withSession { session ->
            session.navigate("/saved?rows=Leyla")
            session.reload()
            session.currentUrl() shouldEndWith "/saved?rows=Leyla"
            session.navigate("/saved?rows=Leyla#/orders")
            session.reload()
            session.waitForText("Leyla", 5.seconds).found shouldBe true
        }

    @Test
    fun `the fields of a button's form are read with a selector each, and which may stay empty`() =
        withSession { session ->
            session.navigate("/order-form")

            val fields = checkNotNull(session.formFields("#send"))
            fields.map { Triple(it.type, it.label, it.optional) } shouldContainExactly
                listOf(
                    Triple("text", "Name", false),
                    Triple("textarea", "Note (optional)", true),
                    Triple("email", "E-mail", false),
                    Triple("select", "Size", false),
                )
            fields.map { it.required } shouldContainExactly listOf(true, false, true, false)
            fields.last().options shouldContainExactly listOf("s")
            session.fillSelector(fields.first().selector, "Leyla")
            session.formFields("#send")!!.size shouldBe 4

            // Without a <form>: the fields nearest around the button; its only field is what it asks for.
            session.formFields("[data-testid=\"post\"]")!!.single().let { it.label to it.optional } shouldBe ("Comment" to false)

            // Field and button right on the page, with no part around both: the page's search and its other form are not theirs.
            session.navigate("/bare-form")
            session.formFields("#order")!!.map { it.label } shouldContainExactly listOf("Name")
        }

    @Test
    fun `what a visitor sees is read from the page, and the screen can be changed and put back`() =
        withSession { session ->
            session.navigate("/facts")

            val facts = checkNotNull(session.pageFacts())

            facts.title shouldBe "Fakt səhifəsi"
            facts.headings shouldBe listOf("Başlıq", "İkinci başlıq")
            facts.description shouldBe "Pətək sınağı"
            facts.language shouldBe "az"
            facts.missingAnchors shouldBe listOf("#yoxdur")
            facts.images.single { it.src.endsWith("/missing.png") }.loaded shouldBe false
            facts.images.single { it.src.startsWith("data:") }.let {
                it.loaded shouldBe true
                it.alt shouldBe null
            }
            facts.links.map { it.url } shouldContain "https://example.org/x"
            // Only the language versions: a stylesheet link is none.
            facts.alternates.map { it.language to it.url.substringAfter("//").substringAfter('/') } shouldBe
                listOf("az" to "facts", "en" to "en/facts")
            val own = checkNotNull(session.resizeViewport(375, 812))
            session.resizeViewport(own.width, own.height) shouldBe Viewport(375, 812)
        }

    @Test
    fun `clearing the cookies ends the session as an expired one would`() =
        withSession { session ->
            login(session, "leyla")
            session.request("GET", "/api/me").status shouldBe 200

            session.clearCookies()

            session.request("GET", "/api/me").status shouldBe 401
        }

    @Test
    fun `forgetting the sign-in clears the cookies and what the site stored in the browser`() =
        withSession { session ->
            login(session, "leyla")
            session.navigate("/me")
            session.readText("#local") shouldBe "local=leyla"

            session.forgetSignIn()

            session.request("GET", "/api/me").status shouldBe 401
            session.navigate("/me")
            session.readText("#local") shouldBe "local=-"
        }

    @Test
    fun `request carries the session cookies and does not follow redirects`() =
        withSession { session ->
            session.request("GET", "/api/me").status shouldBe 401

            login(session, "leyla")

            session.request("GET", "/api/me").let {
                it.status shouldBe 200
                it.body shouldBe "leyla"
            }
            session.request("get", "${site.baseUrl}/api/me").body shouldBe "leyla"
            session.request("GET", "/redirect").status shouldBe 302
            session.request("POST", "/api/echo", """{"a":1}""").let {
                it.status shouldBe 201
                it.body shouldBe """application/json|{"a":1}"""
            }
            // A probe without data goes as an empty form, so a site that reads the form first does not answer 415.
            session.request("POST", "/api/echo").body shouldBe "application/x-www-form-urlencoded|"
        }

    @Test
    fun `a probe carries the token the page itself signed its calls with, and the token is never read back`() =
        withSession { session ->
            session.request("POST", "/api/token-admin").let {
                it.status shouldBe 401
                it.credentials shouldBe emptySet()
            }

            // The page keeps its token in localStorage and signs its own call with it; no cookie is set.
            session.navigate("/token-app")
            session.waitForText("leyla signed in", 5.seconds).found shouldBe true

            session.request("POST", "/api/token-admin").let {
                it.status shouldBe 403
                it.credentials shouldBe setOf("authorization", "x-csrf-token")
                it.body shouldBe "leyla (${SecretRedactor.MASK}) may not do this"
            }
            session.request("GET", "/api/token-me").status shouldBe 200
            session.snapshot().visibleText.let {
                it shouldContain "leyla signed in with"
                it shouldNotContain TokenApp.TOKEN
            }
        }

    @Test
    fun `the page's own timing is read from the browser, its first byte, DOM ready, load, largest paint and no layout shift`() =
        withSession { session ->
            session.navigate("/")

            val timing = session.pageTiming().shouldNotBeNull()

            val firstByte = timing.ttfbMs.shouldNotBeNull()
            timing.loadMs.shouldNotBeNull() shouldBeGreaterThanOrEqual firstByte
            timing.domContentLoadedMs.shouldNotBeNull()
            timing.largestPaintMs.shouldNotBeNull()
            timing.layoutShift shouldBe 0.0
        }

    @Test
    fun `server-sent events are detected from network traffic`() =
        withSession { session ->
            session.navigate("/sse")
            session.waitForText("Yeni elan", 3.seconds).found shouldBe true

            val observation = session.networkObservation()

            observation.transports shouldBe setOf(RealtimeTransport.SSE)
            observation.details shouldContainExactly listOf("SSE ${site.baseUrl}/events")
        }

    @Test
    fun `polling is detected from repeated regular requests`() =
        withSession { session ->
            session.navigate("/polling")
            session.waitForText("poll 5 done", 5.seconds).found shouldBe true

            val observation = session.networkObservation()

            observation.transports shouldBe setOf(RealtimeTransport.POLLING)
            observation.details shouldHaveSize 1
            observation.details.single() shouldStartWith "Polling GET ${site.baseUrl}/api/poll every ~"
        }

    @Test
    fun `websocket use is detected even when the handshake fails`() =
        withSession { session ->
            session.navigate("/ws")
            session.waitForText("closed", 3.seconds).found shouldBe true

            val observation = session.networkObservation()

            observation.transports shouldBe setOf(RealtimeTransport.WEBSOCKET)
            observation.details shouldContainExactly listOf("WebSocket ws://127.0.0.1:${site.baseUrl.port}/socket")
        }

    @Test
    fun `a page without live updates shows no transport`() =
        withSession { session ->
            session.navigate("/form")

            val observation = session.networkObservation()

            observation.transports.shouldBeEmpty()
            observation.details.shouldBeEmpty()
        }

    @Test
    fun `screenshot is a PNG of the viewport`() =
        withSession { session ->
            session.navigate("/form")

            val png = session.screenshot()

            val image = ImageIO.read(ByteArrayInputStream(png)).shouldNotBeNull()
            image.width shouldBe 1280
            image.height shouldBe 800
        }

    @Test
    fun `a look of a still page is steady and keeps one frame`() =
        withSession { session ->
            // Landed further down: the look starts from the top all the same, and its second load is a reload.
            session.navigate("/look/still#bottom")

            val look = session.look(LookRequest(settle = 1.seconds)).shouldNotBeNull()

            look.shots.map { it.kind } shouldBe listOf(LookShotKind.MAIN)
            look.shots.single().let {
                it.width shouldBe 1280
                it.height shouldBe 2420
                decode(it.png).height shouldBe 2420
            }
            look.settled shouldBe true
            look.unsettled.shouldBeEmpty()
            look.viewport shouldBe Viewport(1280, 800)
            look.pageHeight shouldBe 2420
            look.landedPath shouldBe "/look/still"
            look.status shouldBe 200
            look.fonts.shouldBeEmpty()
            look.renderer shouldStartWith "chromium "
            look.renderer shouldEndWith "; headless"
        }

    @Test
    fun `a look keeps the earlier frame of a page whose clock ticks and masks the clock text as time`() =
        withSession { session ->
            session.navigate("/look/clock")

            val look = session.look(LookRequest(maxHeight = 0, loads = 1, settle = 1.seconds)).shouldNotBeNull()

            look.shots.map { it.kind } shouldBe listOf(LookShotKind.MAIN, LookShotKind.MOVED)
            look.shots[0].png.contentEquals(look.shots[1].png) shouldBe false
            look.shots.forEach { shot ->
                shot.height shouldBe 800
                val clock = shot.areas.single()
                clock.reason shouldBe LookAreaReason.TIME_TEXT
                clock.source shouldBe "clock"
                clock.x shouldBeInRange 19..21
                clock.y shouldBeInRange 38..42
                clock.width shouldBeInRange 30..60
            }
        }

    @Test
    fun `a look resets an infinite CSS animation, so two looks are byte-identical`() =
        withSession { session ->
            session.navigate("/look/spinner")
            val request = LookRequest(maxHeight = 0, loads = 1, settle = 1.seconds)

            val first = session.look(request).shouldNotBeNull()
            delay(300)
            val second = session.look(request).shouldNotBeNull()

            first.shots.map { it.kind } shouldBe listOf(LookShotKind.MAIN)
            second.shots.map { it.kind } shouldBe listOf(LookShotKind.MAIN)
            first.shots
                .single()
                .png
                .contentEquals(second.shots.single().png) shouldBe true
        }

    @Test
    fun `a look hides the caret of a field the page keeps focused`() =
        withSession { session ->
            session.navigate("/look/caret")

            val look = session.look(LookRequest(maxHeight = 0, loads = 1, settle = 1.seconds)).shouldNotBeNull()

            // The look blurred the field and the page focused it again: its caret would show in every frame.
            session.isSelectorVisible("#field:focus") shouldBe true
            val image = decode(look.shots.single().png)
            (41..238).all { x -> (41..68).all { y -> image.rgbAt(x, y) == WHITE } } shouldBe true
        }

    @Test
    fun `a look finds selector, data-petek-mask, run text, time text and cross-origin frame areas in page coordinates`() =
        withSession { session ->
            session.navigate("/look/masks")
            val request =
                LookRequest(
                    maxHeight = 0,
                    loads = 1,
                    settle = 1.seconds,
                    selectors = listOf(LookSelector("visual.banner", ".banner"), LookSelector("look_mask:visual.promo", "#promo")),
                    runTexts = listOf(RunText("tester_name", "Leyla Quliyeva"), RunText("tester_email", "leyla@portal.example")),
                    runTag = "ab12",
                )

            val look = session.look(request).shouldNotBeNull()

            val areas = look.shots.single().areas
            val elements = setOf(LookAreaReason.PROFILE, LookAreaReason.STEP, LookAreaReason.MARKUP, LookAreaReason.EMBED)
            // The site's own frame (127.0.0.1) is not masked; the one of another origin (localhost) is.
            areas.filter { it.reason in elements } shouldContainExactlyInAnyOrder
                listOf(
                    LookArea(10, 10, 200, 50, LookAreaReason.PROFILE, "visual.banner"),
                    LookArea(220, 10, 100, 50, LookAreaReason.STEP, "look_mask:visual.promo"),
                    LookArea(10, 70, 300, 30, LookAreaReason.MARKUP, "ticker"),
                    LookArea(10, 270, 200, 100, LookAreaReason.EMBED, "iframe"),
                )
            val texts = areas.filter { it.reason !in elements }
            texts.map { it.reason to it.source } shouldContainExactlyInAnyOrder
                listOf(
                    LookAreaReason.RUN_TEXT to "tester_name",
                    LookAreaReason.RUN_TEXT to "run_mark",
                    LookAreaReason.RUN_TEXT to "tester_email",
                    LookAreaReason.TIME_TEXT to "date",
                    LookAreaReason.TIME_TEXT to "clock",
                    LookAreaReason.TIME_TEXT to "time",
                )

            fun area(source: String) = texts.single { it.source == source }
            // Only the words themselves: the name after the greeting, the date and the time on their line.
            area("tester_name").let {
                it.x shouldBeGreaterThan 40
                it.y shouldBeInRange 108..112
            }
            area("run_mark").y shouldBeInRange 138..142
            area("date").y shouldBeInRange 168..172
            area("clock").x shouldBeGreaterThan area("date").x + area("date").width
            area("time").let { (it.x to it.y) shouldBe (10 to 200) }
            area("tester_email").let { (it.x to it.y) shouldBe (10 to 230) }
            look.anchors shouldContainExactly
                listOf(PageAnchor("#promo", 220, 10, 100, 50), PageAnchor("[data-testid=\"footer\"]", 0, 400, 400, 40))
        }

    @Test
    fun `what does not show is not masked, though its boxes lie over what does`() =
        withSession { session ->
            session.navigate("/look/hidden")
            val request =
                LookRequest(
                    maxHeight = 0,
                    loads = 1,
                    settle = 1.seconds,
                    selectors = listOf(LookSelector("visual.who", ".who"), LookSelector("visual.hero", "#hero")),
                    runTexts = listOf(RunText("tester_name", "Leyla Quliyeva")),
                )

            val areas =
                session
                    .look(request)
                    .shouldNotBeNull()
                    .shots
                    .single()
                    .areas

            // Nothing of the collapsed menu over the picture, the transparent, screen-reader-only, scrolled-away and
            // clipped lines, nor of the shadow root's collapsed parts.
            areas.map { it.reason to it.source } shouldContainExactlyInAnyOrder
                listOf(
                    LookAreaReason.PROFILE to "visual.hero",
                    LookAreaReason.TIME_TEXT to "date",
                    LookAreaReason.TIME_TEXT to "date",
                    LookAreaReason.RUN_TEXT to "tester_name",
                )
            areas.single { it.reason == LookAreaReason.PROFILE } shouldBe LookArea(10, 20, 600, 200, LookAreaReason.PROFILE, "visual.hero")
            val (cut, positioned) = areas.filter { it.reason == LookAreaReason.TIME_TEXT }.sortedBy { it.y }
            // Only the part of the date its 10 px high box shows.
            cut.y shouldBeInRange 320..321
            cut.y + cut.height shouldBe 330
            // Positioned out of a collapsed box that is not its containing block, so shown.
            positioned.y shouldBeInRange 379..382
            areas.single { it.reason == LookAreaReason.RUN_TEXT }.y shouldBeInRange 598..602
        }

    @Test
    fun `a full-page look stops at its height limit and reports the page's real height`() =
        withSession { session ->
            session.navigate("/look/tall")

            val look = session.look(LookRequest(maxHeight = 1_500, loads = 1, settle = 1.seconds)).shouldNotBeNull()

            look.pageHeight shouldBe 3_000
            val image = decode(look.shots.single().png)
            (image.width to image.height) shouldBe (1280 to 1500)
            image.rgbAt(10, 1_400) shouldBe 0x33EE33
        }

    @Test
    fun `a full-page look keeps every CSS pixel of the page at the same image pixel`() =
        withSession { session ->
            session.navigate("/look/tall")

            val look = session.look(LookRequest(maxHeight = 2_000, loads = 1, settle = 1.seconds)).shouldNotBeNull()

            val image = decode(look.shots.single().png)
            (image.width to image.height) shouldBe (1280 to 2000)
            image.rgbAt(1_279, 999) shouldBe 0xEE3333
            image.rgbAt(1_279, 1_000) shouldBe 0x33EE33
        }

    @Test
    fun `a look's frames are asked for at CSS scale, so a screen with more device pixels gives the same image`() {
        // Every session draws one device pixel per CSS pixel, where both scales give the same image: only the request
        // tells them apart.
        val options = PlaywrightBrowserSession.lookShotOptions(maxHeight = 2_000, viewport = Viewport(1280, 800), pageHeight = 3_000)

        options.scale shouldBe ScreenshotScale.CSS
        options.type shouldBe ScreenshotType.PNG
        options.fullPage shouldBe true
        options.clip.shouldNotBeNull().let { listOf(it.x, it.y, it.width, it.height) } shouldBe listOf(0.0, 0.0, 1280.0, 2000.0)
    }

    @Test
    fun `a band one screen high keeps the screen's height in a full-page look`() =
        withSession { session ->
            session.navigate("/look/screen")

            val look = session.look(LookRequest(maxHeight = 2_000, loads = 1, settle = 1.seconds)).shouldNotBeNull()

            val image = decode(look.shots.single().png)
            image.rgbAt(10, 799) shouldBe 0x3333EE
            image.rgbAt(10, 800) shouldBe 0xEE3333
        }

    @Test
    fun `a look loads lazy images below the fold before it is taken`() =
        withSession { session ->
            val before = site.lazyImages.get()
            session.navigate("/look/lazy")
            delay(300)
            site.lazyImages.get() shouldBe before

            val look = session.look(LookRequest(maxHeight = 6_200, loads = 1, settle = 4.seconds)).shouldNotBeNull()

            site.lazyImages.get() shouldBe before + 1
            look.settled shouldBe true
            val image = decode(look.shots.single().png)
            image.height shouldBe 6_100
            image.rgbAt(50, 6_050) shouldBe 0xFF0000
        }

    @Test
    fun `a look reports the path it landed on and the page's status`() =
        withSession { session ->
            session.navigate("/look/old")

            val look = session.look(LookRequest(maxHeight = 0, loads = 1, settle = 1.seconds)).shouldNotBeNull()

            look.landedPath shouldBe "/look/missing"
            look.status shouldBe 404
        }

    @Test
    fun `a page that goes to another address during a look gives no look`() =
        withSession { session ->
            session.navigate("/look/wandering")

            session.look(LookRequest(maxHeight = 0, loads = 1, settle = 1.seconds)).shouldBeNull()
        }

    @Test
    fun `a look whose second load lands on another page gives no look`() =
        withSession { session ->
            session.navigate("/look/once/moved")

            session.look(LookRequest(maxHeight = 0, settle = 1.seconds)).shouldBeNull()
        }

    @Test
    fun `a look whose second load answers with another status gives no look`() =
        withSession { session ->
            // The same page again, but refused: its frame alone would pass for the first load's.
            session.navigate("/look/once/refused")

            session.look(LookRequest(maxHeight = 0, settle = 1.seconds)).shouldBeNull()
        }

    @Test
    fun `a page that goes to another one while it settles is drawn as a look of that page draws it`() =
        withSession { session ->
            session.navigate("/look/still")
            val direct = session.look(LookRequest(maxHeight = 0, loads = 1, settle = 1.seconds)).shouldNotBeNull()
            // The jump comes while the look settles the page: its field loses the focus.
            session.navigate("/look/jump")

            val look = session.look(LookRequest(maxHeight = 0, loads = 1, settle = 1.seconds)).shouldNotBeNull()

            look.landedPath shouldBe "/look/still"
            look.shots
                .single()
                .png
                .contentEquals(direct.shots.single().png) shouldBe true
        }

    @Test
    fun `a page that goes on through two documents while it settles is drawn as the last one`() =
        withSession { session ->
            session.navigate("/look/still")
            val direct = session.look(LookRequest(maxHeight = 0, loads = 1, settle = 1.seconds)).shouldNotBeNull()
            session.navigate("/look/jump-twice")

            val look = session.look(LookRequest(maxHeight = 0, loads = 1, settle = 1.seconds)).shouldNotBeNull()

            look.landedPath shouldBe "/look/still"
            look.shots
                .single()
                .png
                .contentEquals(direct.shots.single().png) shouldBe true
        }

    @Test
    fun `a look keeps the reloaded frame of a page that changes on every load`() =
        withSession { session ->
            session.navigate("/look/still")
            session.navigate("/look/random")

            val look = session.look(LookRequest(maxHeight = 0, settle = 1.seconds)).shouldNotBeNull()

            look.shots.map { it.kind } shouldBe listOf(LookShotKind.MAIN, LookShotKind.RELOADED)
            look.shots[0].png.contentEquals(look.shots[1].png) shouldBe false
            // Opening the same address again replaces the history entry: the back button still leads to the page before.
            session.currentUrl() shouldEndWith "/look/random"
            session.goBack() shouldBe true
            session.currentUrl() shouldEndWith "/look/still"
        }

    @Test
    fun `an invalid mask selector is reported and the look is still taken`() =
        withSession { session ->
            session.navigate("/look/still")
            val selectors = listOf(LookSelector("visual.broken", "div["), LookSelector("visual.title", "h1"))

            val look = session.look(LookRequest(maxHeight = 0, loads = 1, settle = 1.seconds, selectors = selectors)).shouldNotBeNull()

            look.rejectedSelectors shouldBe listOf("div[")
            look.shots.single().areas shouldBe listOf(LookArea(0, 0, 1280, 60, LookAreaReason.PROFILE, "visual.title"))
        }

    @Test
    fun `after a look the page is at the top with no added nodes or attributes`() =
        withSession { session ->
            // The top of the page as a look leaves it drawn (see the next test).
            session.navigate("/look/still")
            session.look(LookRequest(maxHeight = 0, loads = 1, settle = 1.seconds)).shouldNotBeNull()
            val top = session.screenshot()
            session.navigate("/look/still#bottom")
            val dom = session.domSnapshot()
            session.screenshot().contentEquals(top) shouldBe false

            session.look(LookRequest(loads = 1, settle = 1.seconds)).shouldNotBeNull()

            session.screenshot().contentEquals(top) shouldBe true
            session.domSnapshot() shouldBe dom
        }

    @Test
    fun `a look of the first screen and a full-page look draw the page alike`() =
        withSession { session ->
            // Chromium draws a document differently after its first capture beyond the screen; looks are drawn as after it.
            session.navigate("/look/still")
            val screen =
                decode(
                    session
                        .look(LookRequest(maxHeight = 0, loads = 1, settle = 1.seconds))
                        .shouldNotBeNull()
                        .shots
                        .single()
                        .png,
                )
            session.navigate("/look/random")
            session.navigate("/look/still")
            val page =
                decode(
                    session
                        .look(LookRequest(loads = 1, settle = 1.seconds))
                        .shouldNotBeNull()
                        .shots
                        .single()
                        .png,
                )

            page.height shouldBe 2_420
            (0 until screen.height).all { y -> (0 until screen.width).all { x -> screen.rgbAt(x, y) == page.rgbAt(x, y) } } shouldBe true
        }

    @Test
    fun `accessibility and DOM snapshots describe the page`() =
        withSession { session ->
            session.navigate("/form")

            session.accessibilitySnapshot() shouldContain "button \"Göndər\""
            session.domSnapshot() shouldStartWith "<!DOCTYPE html>"
            session.domSnapshot() shouldContain "data-testid=\"submit\""
        }

    @Test
    fun `the context uses the Azerbaijani locale and the Baku time zone`() =
        withSession { session ->
            session.navigate("/env")

            session.readText("#env") shouldBe "az-AZ|Asia/Baku"
        }

    @Test
    fun `only web pages can be opened so local files never reach a snapshot`() =
        withSession { session ->
            listOf("file:///etc/hostname", " FILE:///etc/hostname", "fi\tle:///etc/hostname", "chrome://version", "view-source:/form")
                .forEach { address ->
                    shouldThrow<BrowserActionException> { session.navigate(address) }.message shouldContain
                        "only http(s) addresses and paths are allowed"
                }
            session.currentUrl() shouldBe "about:blank"

            session.navigate("/form")
            session.navigate("${site.baseUrl}/me")
            session.navigate("about:blank")
            session.navigate("//127.0.0.1:${site.baseUrl.port}/form")
            session.currentUrl() shouldBe "${site.baseUrl}/form"
        }

    @Test
    fun `a leading slash stays under the target path`() =
        withSession { session ->
            val nested = site.baseUrl.resolve("/nested/")
            val rooted = sessions.open(SessionOptions("rooted", nested, defaultTimeout = 5.seconds))
            try {
                rooted.navigate("/form")
                rooted.currentUrl() shouldBe "${site.baseUrl}/nested/form"
            } finally {
                rooted.close()
            }
        }

    @Test
    fun `a download link is recorded and the page stays`() =
        withSession { session ->
            session.navigate("/export")

            session.clickSelector("#export")

            val note = session.takeDownloadNote()
            note.shouldNotBeNull()
            note shouldContain "export.xlsx"
            session.currentUrl() shouldEndWith "/export"
            session.takeDownloadNote().shouldBeNull()
        }

    @Test
    fun `a link that answers with an attachment is a download, whatever its address looks like`() =
        withSession { session ->
            session.navigate("/export")

            session.clickSelector("#report")

            val note = session.takeDownloadNote()
            note.shouldNotBeNull()
            note shouldContain "report.xlsx"
            note shouldContain "12 bytes"
            session.currentUrl() shouldEndWith "/export"
        }

    @Test
    fun `the head of a part that opens is listed with its state and can be clicked`() =
        withSession { session ->
            session.navigate("/frames")
            val summary = session.snapshot().elements.single { it.name == "Ətraflı bax" }
            summary.role shouldBe PageSnapshot.DISCLOSURE
            summary.value shouldBe "collapsed"

            session.click(summary.ref)

            session.isTextVisible("Gizli mətn") shouldBe true
            session
                .snapshot()
                .elements
                .single { it.name == "Ətraflı bax" }
                .value shouldBe "expanded"
        }

    @Test
    fun `what is inside a visible frame is listed apart, used by its number and waited for`() =
        withSession { session ->
            session.navigate("/frames")

            val snapshot = session.snapshot()

            snapshot.elements.map { it.name } shouldBe listOf("Adi düymə", "Ətraflı bax")
            snapshot.visibleText shouldNotContain "Çərçivə"
            val frame = snapshot.frames.single()
            frame.label shouldBe "Kart"
            frame.elements.map { it.ref to it.name } shouldBe listOf(3 to "Ad", 4 to "Kartla ödə")
            frame.text shouldContain "Çərçivə mətni"
            session.isTextVisible("Çərçivə mətni") shouldBe true
            session.isTextVisible("Ödənildi") shouldBe false

            frame.address shouldEndWith "/frames/pay"
            session.fill(3, "Aysel", submit = false)
            session.click(4)

            session.waitForText("Ödənildi: Aysel", 5.seconds).found shouldBe true
            session.waitForText("Belə mətn yoxdur", 600.milliseconds).found shouldBe false
        }

    @Test
    fun `a frame of another origin is read with its address, and a password typed into one is masked there too`() =
        withSession { session ->
            session.navigate("/frames/foreign")
            val frame = session.snapshot().frames.single()
            URI(frame.address).host shouldBe "localhost"

            session.fill(frame.elements.single().ref, "Gizli-Sifre-42", submit = false)

            val after = session.snapshot().frames.single()
            after.elements.single().value shouldBe "******"
            after.text shouldNotContain "Gizli-Sifre-42"
            after.text shouldContain "***"
        }

    @Test
    fun `another site's frame never passes for the site's own, whatever document it turns into`() =
        withSession { session ->
            session.navigate("/frames/disguised")

            eventually(5.seconds) {
                val frames = session.snapshot().frames.associateBy { it.label }
                URI(frames.getValue("blob").address).host shouldBe "localhost"
                frames.getValue("blank").address shouldBe ""
                frames.getValue("refused").let { it.readable to it.address } shouldBe (false to "")
            }
            session.snapshot().frames.none { "127.0.0.1" in it.address } shouldBe true
            val liar = session.snapshot().frames.single { it.label == "liar" }
            liar.elements.none { it.name.length > 80 || '\n' in it.name } shouldBe true
        }

    @Test
    fun `a number read in a frame is void once the frame shows another page, even one with the same numbers`() =
        withSession { session ->
            session.navigate("/frames/swap")
            val (other, login) = session.snapshot().frames
            URI(login.address).host shouldBe "127.0.0.1"

            session.click(other.elements.single().ref)
            session.waitForText("Trap", 5.seconds).found shouldBe true

            shouldThrow<BrowserActionException> { session.fill(login.elements.single().ref, "Gizli-42", submit = false) }
                .message
                .orEmpty() shouldContain "take a new snapshot"
        }

    @Test
    fun `a list inside a frame is counted like one of the page, where its text is found`() =
        withSession { session ->
            // An address the browser takes as it is, though it is no valid URI.
            session.navigate("/frames/list?f={a|b}")

            session.isTextVisible("Card 7") shouldBe true
            session.rowsWith("Card 7")!!.let { Triple(it.rows, it.alike, it.inFrame) } shouldBe Triple(1, 2, false)
        }

    @Test
    fun `a file of another name is left alone, so it can still be waited for`() =
        withSession { session ->
            session.navigate("/export")
            val begin = clock.now()
            session.clickSelector("#two")
            eventually(5.seconds) { session.downloads(begin, 1.seconds, Regex("csv$")).size shouldBe 2 }

            session.downloads(begin, 1.seconds, Regex("csv$")).associate { it.name to it.failure } shouldBe
                mapOf("slow.zip" to DownloadedFile.ANOTHER_NAME, "quick.csv" to null)
            session.downloads(begin, 20.seconds, Regex("zip$")).associate { it.name to it.failure } shouldBe
                mapOf("slow.zip" to null, "quick.csv" to null)
        }

    @Test
    fun `a frame that has not loaded is named, and holds neither the tester nor the end of the session`() =
        withSession { session ->
            session.navigate("/frames/waiting")
            session.waitForSelector("iframe[title=Never]", 5.seconds).found shouldBe true

            val frames = withTimeout(5.seconds) { session.snapshot().frames }

            frames.associate { it.label to it.readable } shouldBe mapOf("Never" to false, "Lazy" to false)
            withTimeout(5.seconds) { session.isTextVisible("Çərçivə mətni") } shouldBe false
            withTimeout(5.seconds) { session.waitForText("Çərçivə mətni", 1.seconds).found } shouldBe false
            withTimeout(5.seconds) { session.close() }
        }

    @Test
    fun `a text a frame shows already is no news for a watch, and one found there has only an upper bound`() =
        withSession { session ->
            session.navigate("/frames")

            session.watchText("old", "Çərçivə mətni", exact = false) shouldBe TextWatch.WasThere
            session.watchText("new", "Ödənildi", exact = false) shouldBe TextWatch.NotYet
            session.click(
                session
                    .snapshot()
                    .frames
                    .single()
                    .elements
                    .last()
                    .ref,
            )
            session.waitForText("Ödənildi", 5.seconds).found shouldBe true
            session.stopTextWatch("new") shouldBe TextWatch.Lost
            session.waitForText("Çərçivə mətni", 5.seconds).inFrame shouldBe true
            session.waitForText("Adi düymə", 5.seconds).inFrame shouldBe false
        }

    @Test
    fun `a button without a box of its own or not drawn yet is listed and clicked, a hidden one is not`() =
        withSession { session ->
            session.navigate("/hard-to-see")

            val elements = session.snapshot().elements

            elements.map { it.name } shouldBe listOf("Boxless", "No details", "Far below", "Save", "Boxless far below")
            elements[1].value shouldBe null
            for ((element, title) in listOf(elements[0] to "boxless", elements[2] to "far")) {
                session.click(element.ref)
                session.snapshot().title shouldBe title
            }
        }

    @Test
    fun `every file the page gave is listed since a moment, also one its script made after the click`() =
        withSession { session ->
            session.navigate("/export")
            val begin = clock.now()
            session.clickSelector("#report")
            session.clickSelector("#late")

            eventually(5.seconds) {
                session.downloads(begin, 5.seconds).map { it.name to it.bytes } shouldBe
                    listOf("report.xlsx" to 12L, "late.csv" to 3L)
            }
            session.downloads(clock.now(), 5.seconds).shouldBeEmpty()
        }

    @Test
    fun `a file that never ends is given up and holds neither the next file nor the session`() =
        withSession { session ->
            session.navigate("/export")
            val begin = clock.now()
            session.clickSelector("#endless")
            eventually(5.seconds) { session.downloads(begin, 1.seconds).size shouldBe 1 }
            session.clickSelector("#report")

            val files = withTimeout(10.seconds) { session.downloads(begin, 1.seconds) }

            files.map { it.name } shouldBe listOf("endless.csv", "report.xlsx")
            files.first().failure shouldBe "still coming after 1 s"
            files.last().failure shouldBe null
            withTimeout(5.seconds) { session.currentUrl() } shouldEndWith "/export"
        }

    @Test
    fun `an endless file name is shortened and keeps its ending`() =
        withSession { session ->
            session.navigate("/export")
            val begin = clock.now()
            session.clickSelector("#longname")

            val name = session.downloads(begin, 5.seconds).single().name

            name.length shouldBe 200
            name shouldEndWith ".txt"
        }

    @Test
    fun `a file that opens in a tab of its own is listed`() =
        withSession { session ->
            session.navigate("/export")
            val begin = clock.now()
            session.clickSelector("#newtab")

            eventually(5.seconds) { session.downloads(begin, 5.seconds).map { it.name } shouldBe listOf("report.xlsx") }
        }

    @Test
    fun `a link the server answers with nothing stays on the page and is not taken for a download`() =
        withSession { session ->
            session.navigate("/export")

            session.clickSelector("#nothing")

            session.takeDownloadNote().shouldBeNull()
            session.currentUrl() shouldEndWith "/export"
        }

    @Test
    fun `a link whose address ends in a file name but opens a page is followed, not waited on as a download`() =
        withSession { session ->
            session.navigate("/export")

            session.clickSelector("#guide")

            session.takeDownloadNote().shouldBeNull()
            session.currentUrl() shouldEndWith "/guide.pdf"
        }

    @Test
    fun `a covered target reports the intercept without waiting out the timeout`() =
        withSession(defaultTimeout = 8.seconds) { session ->
            session.navigate("/covered")

            val elapsed =
                measureTime {
                    val failure = shouldThrow<BrowserActionException> { session.clickSelector("#under") }
                    failure.message shouldContain "intercepts pointer events"
                }

            elapsed shouldBeLessThan 4.seconds
        }

    @Test
    fun `navigation failures are reported as browser action failures`() =
        withSession { session ->
            val closedPort = ServerSocket(0).use { it.localPort }
            val url = "http://127.0.0.1:$closedPort/"

            val failure = shouldThrow<BrowserActionException> { session.navigate(url) }

            failure.message shouldBe
                "navigate to $url failed: net::ERR_CONNECTION_REFUSED at $url (navigating to \"$url\", waiting until \"load\")"
        }

    @Test
    fun `a failed fill never repeats the typed text`() =
        withSession(defaultTimeout = 300.milliseconds) { session ->
            session.navigate("/form")

            val failure =
                shouldThrow<BrowserActionException> {
                    session.fillSelector("#does-not-exist", "super-secret-password")
                }

            failure.message shouldNotContain "super-secret-password"
            failure.message shouldContain "fill #does-not-exist failed"
        }

    @Test
    fun `close is idempotent and a closed session refuses further work`() =
        runBlocking<Unit> {
            val session = sessions.open(SessionOptions("closing", site.baseUrl)) as PlaywrightBrowserSession
            session.threadName shouldBe "browser-closing"
            liveThreadNames() shouldContain "browser-closing"

            session.close()
            session.close()

            shouldThrow<BrowserActionException> { session.snapshot() }.message shouldBe "browser session 'closing' is closed"
            liveThreadNames().filter { it == "browser-closing" }.shouldBeEmpty()
        }

    @Test
    fun `a call still queued when the session closes fails as closed`() =
        runBlocking<Unit> {
            val session = sessions.open(SessionOptions("queued", site.baseUrl))
            session.navigate("/form")
            // UNDISPATCHED hands each call to the session thread in this order: the wait runs, the snapshot queues.
            // The wait is long and the close comes after a pause, so on a slow machine the session thread has
            // picked up the wait (it must be running, not queued) and has not finished it when the close arrives.
            val waiting = async(start = CoroutineStart.UNDISPATCHED) { session.waitForText("heç vaxt", 10.seconds) }
            val queued = async(start = CoroutineStart.UNDISPATCHED) { runCatching { session.snapshot() } }
            delay(300.milliseconds)

            session.close()

            waiting.await().found shouldBe false
            queued.await().exceptionOrNull()?.message shouldBe "browser session 'queued' is closed"
        }

    @Test
    fun `a confirm dialog is accepted and reported once with its type and message`() =
        withSession { session ->
            session.navigate("/dialogs")
            val before = clock.now()

            session.clickSelector("#confirm")

            session.readText("#answer") shouldBe "silindi"
            val dialogs = session.drainDialogs()
            dialogs.map { it.type to it.message } shouldContainExactly listOf(DialogType.CONFIRM to "Bileti silək?")
            (dialogs.single().at.monotonicNanos >= before.monotonicNanos) shouldBe true
            session.drainDialogs().shouldBeEmpty()
        }

    @Test
    fun `a prompt gets its default text and every dialog is reported in the order it opened`() =
        withSession { session ->
            session.navigate("/dialogs")

            session.clickSelector("#prompt")
            session.readText("#answer") shouldBe "ad=Əli"
            session.clickSelector("#alert")

            session.readText("#answer") shouldBe "bağlandı"
            val dialogs = session.drainDialogs()
            dialogs.map { it.type to it.message } shouldContainExactly
                listOf(DialogType.PROMPT to "Adınız?", DialogType.ALERT to "Yadda saxlandı")
            (dialogs[0].at.monotonicNanos <= dialogs[1].at.monotonicNanos) shouldBe true
        }

    @Test
    fun `a dialog echoing a typed password shows it masked`() =
        withSession { session ->
            session.navigate("/dialogs")
            session.fillSelector("#pw", "Gizli-Parol-77")

            session.clickSelector("#echo")

            session.readText("#answer") shouldBe "göstərildi"
            val message = session.drainDialogs().single().message
            message shouldBe "Şifrəniz: ${SecretRedactor.MASK}"
            message shouldNotContain "Gizli-Parol-77"
        }

    @Test
    fun `a page without dialogs reports none`() =
        withSession { session ->
            session.navigate("/form")
            session.clickSelector("[data-testid=submit]")

            session.drainDialogs().shouldBeEmpty()
        }

    @Test
    fun `a form post is recorded with the redirect that accepted it and a repeat with the refusal`() =
        withSession { session ->
            session.navigate("/ticket?id=form-race")
            val start = clock.now()

            session.clickSelector("#approve")
            session.currentUrl() shouldContain "approved=1"
            session.clickSelector("#approve")

            session.waitForText("Bu müraciət artıq qərarlaşdırılıb", 3.seconds).found shouldBe true
            val mutations = session.mutations(start)
            mutations.map { it.describe() } shouldContainExactly
                listOf("POST /tickets/form-race/approve -> 303", "POST /tickets/form-race/approve -> 409")
            mutations.forEach { it.at.monotonicNanos shouldBeGreaterThanOrEqualTo start.monotonicNanos }
            (mutations[0].at.monotonicNanos <= mutations[1].at.monotonicNanos) shouldBe true
        }

    @Test
    fun `fetch calls that change something are recorded with their answers and reads are not`() =
        withSession { session ->
            session.navigate("/ticket?id=api-race")
            val start = clock.now()

            listOf("#api" to "call 1: POST 200", "#api" to "call 2: POST 409", "#update" to "call 3: PUT 200")
                .plus(listOf("#delete" to "call 4: DELETE 403", "#read" to "call 5: GET 401"))
                .forEach { (button, result) ->
                    session.clickSelector(button)
                    session.waitForText(result, 3.seconds).found shouldBe true
                }

            session.mutations(start).map { it.describe() } shouldContainExactly
                listOf(
                    "POST /api/tickets/api-race/approve -> 200",
                    "POST /api/tickets/api-race/approve -> 409",
                    "PUT /api/tickets/api-race -> 200",
                    "DELETE /api/tickets/api-race -> 403",
                )
        }

    @Test
    fun `a double click presses the button twice`() =
        withSession { session ->
            session.navigate("/ticket?id=double")
            val start = clock.now()

            session.doubleClickSelector("#api")

            session.waitForText("call 2: POST 409", 3.seconds).found shouldBe true
            session.mutations(start).size shouldBe 2
        }

    @Test
    fun `only the requests answered since the given time are returned`() =
        withSession { session ->
            session.navigate("/ticket?id=window")
            session.clickSelector("#api")
            session.waitForText("call 1: POST 200", 3.seconds).found shouldBe true
            // Catch up on everything answered so far, then mark the start of the next action.
            session.mutations(clock.now())
            val actionStart = clock.now()

            session.clickSelector("#api")
            session.waitForText("call 2: POST 409", 3.seconds).found shouldBe true

            session.mutations(actionStart).map { it.describe() } shouldContainExactly listOf("POST /api/tickets/window/approve -> 409")
        }

    @Test
    fun `page loads and the session's own probes are not the page's mutations`() =
        withSession { session ->
            val start = clock.now()
            session.navigate("/ticket?id=probe")

            session.request("POST", "/api/echo", "{}").status shouldBe 201
            session.request("POST", "/api/tickets/probe/approve").status shouldBe 200

            session.mutations(start).shouldBeEmpty()
        }

    private suspend fun login(
        session: BrowserSession,
        user: String,
    ) {
        session.navigate("/login")
        session.fillSelector("[data-testid=user]", user)
        session.clickSelector("[data-testid=login]")
        session.waitForText("Salam, $user", 3.seconds).found shouldBe true
    }

    private fun decode(png: ByteArray): BufferedImage = ImageIO.read(ByteArrayInputStream(png)).shouldNotBeNull()

    private fun BufferedImage.rgbAt(
        x: Int,
        y: Int,
    ): Int = getRGB(x, y) and RGB

    private fun liveThreadNames(): List<String> =
        Thread
            .getAllStackTraces()
            .keys
            .filter { it.isAlive }
            .map { it.name }

    private companion object {
        const val RGB = 0xFFFFFF
        const val WHITE = 0xFFFFFF

        /**
         * Pages whose text appears one second after they load, the element stamped with that moment: appended to the
         * document, revealed by a style change, and inside a shadow root, which no change of the document announces.
         */
        val LATE_TEXTS =
            listOf(
                Triple("/slow", "Hazırdır", "#ready"),
                Triple("/reveal", "Gizli elan", "#late"),
                Triple("/late-shadow", "Kölgədən gələn elan", "#stamp"),
            )
    }

    @Test
    fun `while writes are held nothing a page sends reaches the site, and it is told what was stopped`() =
        withSession { session ->
            val writes = site.writes.get()
            session.navigate("/")
            session.holdWrites(emptySet()) shouldBe true

            session.navigate("/write-elsewhere?to=/api/write")
            session.waitForText("blocked", 5.seconds).found shouldBe true

            site.writes.get() shouldBe writes
            session.stoppedWrites().single() shouldContain "/api/write"
            session.stoppedWrites() shouldBe emptyList()
            session.releaseWrites()
        }

    @Test
    fun `a dialog opened at the end of a very long page is in the snapshot and shown first`() =
        withSession { session ->
            session.navigate("/long")
            val before = session.snapshot()
            before.elements.size shouldBe 3000
            before.elements.first().inView shouldBe true
            before.elements.last().inView shouldBe false
            before.dialogText shouldBe ""

            session.click(before.elements.first { it.name == "Recall 1" }.ref)
            val after = session.snapshot()

            after.elements.size shouldBe 3000
            after.elements.filter { it.inDialog }.map { it.name } shouldContainExactly listOf("Keep it", "Confirm the recall")
            after.dialogText shouldContain "Recall the leave?"
            after.dialogText shouldNotContain "Never shown"
            after.render() shouldContain "button \"Confirm the recall\""
            session.click(after.elements.first { it.name == "Confirm the recall" }.ref)
        }
}
