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

import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

class BotCheckTest {
    private fun page(
        text: String,
        title: String = "shop.test",
        elements: List<PageElement> = emptyList(),
    ) = PageSnapshot("https://shop.test/", title, elements, text)

    private fun element(role: String) = PageElement(1, role, "Name", "div", null, null, true)

    @Test
    fun `a short page that asks whether the visitor is a human is a bot check`() {
        for (text in listOf(
            "Please wait while your request is being verified...",
            "Checking your browser before accessing shop.test.",
            "shop.test\nVerify you are human by completing the action below.",
            "İNSAN OLDUĞUNUZU TƏSDİQLƏYİN",
            "Подтвердите, что вы человек",
        )) {
            page(text).isBotCheck shouldBe true
        }
        page("One second", title = "Just a moment...").isBotCheck shouldBe true
        page("Verify you are human", elements = listOf(element("checkbox"), element("link"))).isBotCheck shouldBe true
    }

    @Test
    fun `a page of the site that says such words is none`() {
        page("How we fight bots. " + "A visitor reads \"Verify you are human\" and waits. ".repeat(20)).isBotCheck shouldBe false
        page("Sign in\nE-mail\nVerify you are human", elements = listOf(element("textbox"), element("button"))).isBotCheck shouldBe false
        page("Verify you are human", elements = List(20) { element("link") }).isBotCheck shouldBe false
        // A site's own waiting text, and an empty page.
        page("Just a moment...").isBotCheck shouldBe false
        page("Please wait").isBotCheck shouldBe false
        page("", title = "").isBotCheck shouldBe false
    }

    @Test
    fun `an answer that was only asked for is judged by the text of its page`() {
        val check = "<!DOCTYPE html><head><title>Just a moment...</title><style>p{}</style></head><body><p>One second</p></body>"
        HttpProbeResult(403, check).isBotCheck shouldBe true
        HttpProbeResult(503, "<html><body><h1>Checking your <b>browser</b> before accessing</h1></body></html>").isBotCheck shouldBe true

        HttpProbeResult(403, "<html><title>Forbidden</title><body>You may not see this</body></html>").isBotCheck shouldBe false
        HttpProbeResult(200, "<html><script>say('verify you are human')</script><body>Orders</body></html>").isBotCheck shouldBe false
        HttpProbeResult(200, "<form><input type=email name=mail> Verify you are human</form>").isBotCheck shouldBe false
        HttpProbeResult(200, "{\"text\": \"verify you are human\"}").isBotCheck shouldBe false
    }

    @Test
    fun `an answer full of marks that never close is judged at once`() {
        for (mark in listOf("<!--", "<script>", "<title>", "<input ", "<", "< ", "<a>")) {
            val answer = HttpProbeResult(200, "<html>" + mark.repeat(40_000))
            measureTime { answer.isBotCheck shouldBe false } shouldBeLessThan 1.seconds
        }
    }

    @Test
    fun `what a page does not show is not read as its text`() {
        val words = "verify you are human"
        HttpProbeResult(200, "<html><!-- $words --><p>Orders</p></html>").isBotCheck shouldBe false
        HttpProbeResult(200, "<html><p>Orders</p><STYLE>$words</STYLE><script>$words").isBotCheck shouldBe false
        HttpProbeResult(200, "<html><p>1 < 2</p><p>Verify you are <!-- x --><b>human</b></p></html>").isBotCheck shouldBe true
    }
}
