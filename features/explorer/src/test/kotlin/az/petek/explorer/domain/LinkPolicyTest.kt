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

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Test
import java.net.URI
import java.time.Duration

class LinkPolicyTest {
    private val policy = LinkPolicy(SiteOrigin.of(URI("https://site.test")))

    private fun verdict(
        url: String,
        text: String = "",
    ) = policy.verdict(URI(url), text)

    @Test
    fun `same-origin pages are followed`() {
        verdict("https://site.test/tickets") shouldBe LinkVerdict.Follow
        verdict("https://site.test/tickets/t1?tab=history", "Noutbuk işləmir") shouldBe LinkVerdict.Follow
    }

    @Test
    fun `other hosts, ports and schemes are never followed`() {
        verdict("https://other.test/") shouldBe LinkVerdict.Skip(SkipReason.OTHER_ORIGIN)
        verdict("https://site.test:8443/") shouldBe LinkVerdict.Skip(SkipReason.OTHER_ORIGIN)
        verdict("http://site.test/") shouldBe LinkVerdict.Skip(SkipReason.OTHER_ORIGIN)
        verdict("ftp://site.test/file") shouldBe LinkVerdict.Skip(SkipReason.NOT_WEB)
    }

    @Test
    fun `logout and delete looking links are skipped by path or by text in both languages`() {
        verdict("https://site.test/logout") shouldBe LinkVerdict.Skip(SkipReason.UNSAFE)
        verdict("https://site.test/account/sign-out") shouldBe LinkVerdict.Skip(SkipReason.UNSAFE)
        verdict("https://site.test/tickets/t1/delete") shouldBe LinkVerdict.Skip(SkipReason.UNSAFE)
        verdict("https://site.test/x?action=remove") shouldBe LinkVerdict.Skip(SkipReason.UNSAFE)
        verdict("https://site.test/session/end", "Çıxış") shouldBe LinkVerdict.Skip(SkipReason.UNSAFE)
        verdict("https://site.test/tickets/t1/x", "Sil") shouldBe LinkVerdict.Skip(SkipReason.UNSAFE)
        verdict("https://site.test/newsletter", "Unsubscribe") shouldBe LinkVerdict.Skip(SkipReason.UNSAFE)
        verdict("https://site.test/p", "Log out") shouldBe LinkVerdict.Skip(SkipReason.UNSAFE)
    }

    @Test
    fun `percent-encoded, upper-case and ascii spellings of unsafe words are recognised too`() {
        verdict("https://site.test/%C3%A7%C4%B1x%C4%B1%C5%9F") shouldBe LinkVerdict.Skip(SkipReason.UNSAFE)
        verdict("https://site.test/account/log%6Fut") shouldBe LinkVerdict.Skip(SkipReason.UNSAFE)
        verdict("https://site.test/p", "ÇIXIŞ") shouldBe LinkVerdict.Skip(SkipReason.UNSAFE)
        verdict("https://site.test/hesab/cixis") shouldBe LinkVerdict.Skip(SkipReason.UNSAFE)
        verdict("https://site.test/p", "İMTİNA") shouldBe LinkVerdict.Skip(SkipReason.UNSAFE)
    }

    @Test
    fun `links that decide something are never followed, the pages that list decisions are`() {
        verdict("https://site.test/tickets/t1/approve") shouldBe LinkVerdict.Skip(SkipReason.UNSAFE)
        verdict("https://site.test/leave/7?do=reject") shouldBe LinkVerdict.Skip(SkipReason.UNSAFE)
        verdict("https://site.test/tickets/t1/x", "Təsdiqlə") shouldBe LinkVerdict.Skip(SkipReason.UNSAFE)
        verdict("https://site.test/tickets/t1/y", "Rədd et") shouldBe LinkVerdict.Skip(SkipReason.UNSAFE)
        verdict("https://site.test/approvals", "Approvals") shouldBe LinkVerdict.Follow
        verdict("https://site.test/tesdiqler", "Təsdiqlər") shouldBe LinkVerdict.Follow
    }

    @Test
    fun `words that merely contain a short unsafe word are not unsafe`() {
        verdict("https://site.test/silver", "Silver plan") shouldBe LinkVerdict.Follow
        verdict("https://site.test/dropdown-demo") shouldBe LinkVerdict.Follow
        verdict("https://site.test/login", "Daxil ol") shouldBe LinkVerdict.Follow
    }

    @Test
    fun `machine endpoints and downloads are not pages`() {
        verdict("https://site.test/api/tickets/t1/comments") shouldBe LinkVerdict.Skip(SkipReason.NOT_A_PAGE)
        verdict("https://site.test/test/otp/+99450") shouldBe LinkVerdict.Skip(SkipReason.NOT_A_PAGE)
        verdict("https://site.test/graphql") shouldBe LinkVerdict.Skip(SkipReason.NOT_A_PAGE)
        verdict("https://site.test/files/report.PDF") shouldBe LinkVerdict.Skip(SkipReason.DOWNLOAD)
        verdict("https://site.test/testimonials") shouldBe LinkVerdict.Follow
    }

    @Test
    fun `robots rules keep their paths out`() {
        val robots = RobotsRules.parse("User-agent: *\nDisallow: /admin\n")
        val guarded = LinkPolicy(SiteOrigin.of(URI("https://site.test")), robots)
        guarded.verdict(URI("https://site.test/admin/users")) shouldBe LinkVerdict.Skip(SkipReason.ROBOTS)
        LinkPolicy(SiteOrigin.of(URI("https://site.test")), closed = { it.startsWith("/db") })
            .verdict(URI("https://site.test/db.htm")) shouldBe LinkVerdict.Skip(SkipReason.CLOSED)
        guarded.verdict(URI("https://site.test/tickets")) shouldBe LinkVerdict.Follow
    }
}

class RobotsRulesTest {
    @Test
    fun `the most specific rule wins and allow wins a tie`() {
        val rules =
            RobotsRules.parse(
                """
                User-agent: *
                Disallow: /private
                Allow: /private/public
                Disallow: /*.json${'$'}
                Disallow:
                """.trimIndent(),
            )
        rules.allows("/private/secret") shouldBe false
        rules.allows("/private/public/page") shouldBe true
        rules.allows("/data/items.json") shouldBe false
        rules.allows("/data/items.json?x=1") shouldBe true
        rules.allows("/tickets") shouldBe true
        rules.disallowCount shouldBe 2
    }

    @Test
    fun `a group for petek replaces the generic group`() {
        val rules =
            RobotsRules.parse(
                """
                # comment
                User-agent: *
                Disallow: /

                User-agent: googlebot
                User-agent: PetekBot
                Disallow: /internal
                """.trimIndent(),
                agent = "petekbot",
            )
        rules.allows("/tickets") shouldBe true
        rules.allows("/internal/x") shouldBe false
    }

    @Test
    fun `a blank user agent line does not make a group apply to petek`() {
        val rules =
            RobotsRules.parse(
                """
                User-agent:
                Disallow: /

                User-agent: *
                Disallow: /admin
                """.trimIndent(),
            )

        rules.allows("/tickets") shouldBe true
        rules.allows("/admin/users") shouldBe false
    }

    private fun closedBy(rule: String) = { path: String -> !RobotsRules.parse("User-agent: *\nDisallow: $rule").allows(path) }

    @Test
    fun `a star stands for anything and a dollar for the end`() {
        val between = closedBy("/a*b$")
        listOf("/ab", "/a/x/b", "/abb", "/ab/ab").map(between) shouldBe List(4) { true }
        listOf("/abc", "/a", "/b", "/xab", "/ab?x=1").map(between) shouldBe List(5) { false }

        val whole = closedBy("/cart$")
        listOf("/cart", "/cart/1", "/carts").map(whole) shouldBe listOf(true, false, false)

        val inside = closedBy("/*/edit")
        listOf("/items/7/edit", "/items/7/edit/now", "/edit").map(inside) shouldBe listOf(true, true, false)

        // One letter is not both the end of the beginning and the end.
        closedBy("/aba*ba$")("/aba") shouldBe false
        closedBy("/*")("/anything") shouldBe true
        closedBy("/a**b")("/a/b") shouldBe true
    }

    @Test
    fun `a rule of many stars on a long path is answered at once`() {
        val rule = "/" + "*a".repeat(200) + "*b"
        val path = "/" + "a".repeat(50_000)

        assertTimeoutPreemptively(Duration.ofSeconds(5)) {
            closedBy(rule)(path) shouldBe false
            closedBy("$rule$")(path) shouldBe false
            closedBy(rule)(path + "b") shouldBe true
        }
    }

    @Test
    fun `a file that begins with a byte order mark keeps its first group`() {
        RobotsRules.parse("\uFEFFUser-agent: *\nDisallow: /private").allows("/private/x") shouldBe false
    }

    @Test
    fun `letters and their escapes are one address, whichever of them the rule is written with`() {
        val escaped = "/%D0%BA%D0%B0%D0%B1%D0%B8%D0%BD%D0%B5%D1%82"
        for (rule in listOf("/кабинет", escaped, escaped.lowercase())) {
            for (path in listOf("/кабинет/1", "$escaped/1", "${escaped.lowercase()}/1")) closedBy(rule)(path) shouldBe true
            closedBy(rule)("/касса") shouldBe false
        }
        closedBy("/%7Euser")("/~user") shouldBe true
        closedBy("/*кабинет$")("/x/$escaped".replace("//", "/")) shouldBe true
        // An escaped slash or star is no slash and no star.
        closedBy("/a%2Fb")("/a/b") shouldBe false
        closedBy("/a%2Ab")("/axb") shouldBe false
        closedBy("/50%")("/50%/x") shouldBe true
    }

    @Test
    fun `no rules allow everything`() {
        RobotsRules.NONE.allows("/anything") shouldBe true
        RobotsRules.parse("garbage without colons").allows("/x") shouldBe true
    }
}

class KeywordsTest {
    @Test
    fun `instructions yield meaningful words without stop words`() {
        Keywords.of("Test the ticket approval and elanlar, please") shouldBe setOf("ticket", "approval", "elanlar")
        Keywords.of(null) shouldBe emptySet()
    }

    @Test
    fun `azerbaijani spellings fold to one word, upper case and ascii included`() {
        Keywords.fold("ÇIXIŞ") shouldBe "cixis"
        Keywords.fold("Çıxış") shouldBe "cixis"
        Keywords.fold("İMTİNA") shouldBe "imtina"
        Keywords.words("İMTİNA ET").map(Keywords::fold) shouldBe listOf("imtina", "et")
        Keywords.matches("müraciət", "muracietler") shouldBe true
        Keywords.containsStem("ƏLAVƏ ET", setOf("əlavə")) shouldBe true
        Keywords.containsPhrase("Sistemə daxil olun", "daxil ol") shouldBe false
        Keywords.containsPhrase("Hesaba DAXİL OL", "daxil ol") shouldBe true
    }

    @Test
    fun `words match by shared stems`() {
        Keywords.matches("ticket", "tickets") shouldBe true
        Keywords.matches("elanlar", "elan") shouldBe true
        Keywords.matches("an", "announcement") shouldBe false
        Keywords.score(setOf("ticket", "approval"), "/tickets/{id} Approve ticket") shouldBe 1
    }

    @Test
    fun `a button that empties or stops the whole site is never pressed, a page of its owner is known by its path`() {
        listOf("Clean", "Initialize", "Shutdown", "Reset database", "BAZANI TƏMİZLƏ").forEach {
            LinkPolicy.looksIrreversible(it) shouldBe true
        }
        listOf("Reset password", "Cleaning service", "Startup name", "Clear filter").forEach {
            LinkPolicy.looksIrreversible(it) shouldBe
                false
        }
        listOf("/bank/admin.htm", "/admin", "/shop/admin/settings", "/#/admin/users").forEach { LinkPolicy.isAdminPage(it) shouldBe true }
        listOf("/administrative-court", "/tickets", "/").forEach { LinkPolicy.isAdminPage(it) shouldBe false }
    }

    @Test
    fun `a route after the hash is judged like a path`() {
        LinkPolicy(SiteOrigin.of(URI("https://site.test"))).verdict(URI("https://site.test/#/logout")) shouldBe
            LinkVerdict.Skip(SkipReason.UNSAFE)
    }
}
