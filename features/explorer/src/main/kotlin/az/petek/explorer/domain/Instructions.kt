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

import java.net.URI

/**
 * What the owner's instructions say, taken apart: the texts about where to go ([wishes]) and those about what to leave alone
 * ([forbidden]). A sentence without any word of refusing is a wish. In one that has such a word an address is a wish only when
 * the sentence clearly asks for it and refuses something else; in doubt it is forbidden: a page left out by mistake is named in
 * the notes and asked for again, a page worked on against the owner's word is not undone.
 *
 * An order without an object of its own ("do not touch") is about the address beside it, before it or in the sentence before.
 */
internal class Instructions private constructor(
    val wishes: List<String>,
    val forbidden: List<String>,
) {
    /** One part of a sentence between commas, dashes, brackets and words such as "but". */
    private class Clause(
        val text: String,
    ) {
        private val plain = plainly(text)
        private val no = NO.find(plain)
        private val at = plain.indexOf(ADDRESS)
        val address = at >= 0

        /** What is to be checked, "check that a guest cannot open it", refuses nothing to the tester; "make sure that" may. */
        val states = STATES.find(plain)?.let { no == null || it.range.first < no.range.first } == true
        val refuses = no != null && !states

        /** An order to go somewhere; "customers use /x" is none, so an English one stands first or behind "you may". */
        val goes = !refuses && (STARTS.containsMatchIn(plain) || GOES.containsMatchIn(plain))

        /** Whether the refusal has an object that is no address: "do not delete anything", "avoid duplicates", but not "do not touch". */
        private val rest = NO.replace(plain, " ")
        private val names = NAMES.containsMatchIn(NOTHING_NAMED.replace(rest, " "))
        private val narrow = NARROW.containsMatchIn(plain)
        val aboutElse = refuses && (address || names || narrow || ELSE.containsMatchIn(plain))

        /** "Do not delete, edit or open /x" goes on: only an object ends such an order. */
        val goesOn = refuses && !address && !names && !ANYTHING.containsMatchIn(plain)

        /** "Do not touch it", "do not go there", "hands off": about what was said before. */
        val pointsBack = refuses && !address && !SAYS_SO.containsMatchIn(plain) && (!aboutElse || BACK.containsMatchIn(plain))
    }

    companion object {
        private const val IN = "(?<![\\p{L}\\p{M}\\p{N}])"
        private const val OUT = "(?![\\p{L}\\p{M}\\p{N}])"
        private const val ADDRESS = "/x"
        private val LINK = Regex("https?://[^\\s\"'<>`]+", RegexOption.IGNORE_CASE)

        /** Also `/-/admin`, `/~sam` and a whole part such as `/-/`; a sign alone (`/@`) is none. */
        private val PATH =
            Regex(
                "(?<![\\p{L}\\p{N}/:._<])/(?:(?:[-~@]/)*(?:[\\p{L}\\p{N}#_]|[~@](?=-?[\\p{L}\\p{N}_]))[\\p{L}\\p{N}_~%.+@#!?=&{}/-]*|[-~@]/)",
            )
        private val AFTER = charArrayOf('.', ',', ';', ':', '!', '?', ')', '/')
        private val SENTENCE_END = Regex("(?<=[.!?])\\s+")
        private val ITEM = Regex("^\\s*(?:[^\\p{L}\\p{N}\\s]|\\p{N}{1,2}[.)]|\\p{L}\\))")
        private val CLAUSE =
            Regex(
                "[;:–—()]|,(?=\\s)(?!\\s+(?:что|почему|that|whether|why|ki|niyə|neden)\\s)|\\s-\\s|\\s(?:and|but|so|və|" +
                    "amma|lakin|ancaq|и|но|а|ve|ama|fakat)(?=\\s)|\\s(?=(?:without|except|excluding|apart from|" +
                    "other than|instead of|rather than|кроме|вместо|помимо|за исключением|без)\\s)|" +
                    "\\s(?=не\\s+\\p{L}+(?:(?<!с)я|ясь|в|вшись)\\s)|(?<=\\p{L}m[aəe]d[aəe]n)\\s",
                RegexOption.IGNORE_CASE,
            )

        /** Two refusals, or a kind word, that ask for the thing ("don't forget /labels"), and words of refusing that order nothing. */
        private val MEANT_WELL =
            Regex(
                "$IN(?:(?:do\\s+not|don't|never|not|cannot|can't)\\s+(?:be\\s+)?" +
                    "(?:forget|miss|overlook|worry|hesitate|stop|skip|ignore|avoid|omit|exclude|leave\\s+out|only|just|limit)" +
                    "|not\\s+(?:signed|logged|registered|empty|found|valid)|no\\s+(?:matter|doubt|problem)|" +
                    "40[13]\\s+forbidden|without(?!\\s+(?:/|(?:touch|open|enter|visit|test|chang|go|us|edit)ing$OUT))|" +
                    "no(?:thing|where)\\s+else|(?:başqa\\s+heç\\s+(?:nə|yer)|başka\\s+hiçbir\\s+(?:şey|" +
                    "yer))(?=[\\s.!]*$)|do\\s+not\\s+leave(?!.*\\sopen)|don't\\s+leave(?!.*\\sopen)|" +
                    // Who is signed in and what that one may do, unless it is said about an address.
                    "(?:(?:(?:do\\s+not|don't|no|not)\\s+need\\s+(?:to\\s+|for\\s+)?(?:an?\\s+)?|no\\s+)" +
                    "(?:log|sign|regist|account|password|captcha)\\p{L}*(?:\\s+(?:in|up|needed|required|necessary))?(?=[\\s.!]*$)|" +
                    "(?<=with\\s|has\\s)no\\s+(?:access\\s+)?(?:rights|permissions?|role|data|account|password)|" +
                    "(?:blocked|private|read-only|restricted)\\s+(?:user|account|role|member|customer|guest)s?)(?!.*/x)|" +
                    // How the site is ("does not open", "is not loading"), not what a tester is to do.
                    "(?<!(?:you|we|they|agents?|testers?|robots?|bots?|crawler|ai|team)\\s)(?:(?:does\\s+not|doesn't|" +
                    "did\\s+not|didn't)\\s+" +
                    "(?:open|load|work|save|show|respond|appear|start|crash|accept|react|refresh|update)$OUT|" +
                    "(?:is|are)(?:\\s+not|n't)(?=\\s+(?:load|open|work|sav|show|respond)ing))(?!.*(?:/x|tester))|" +
                    "(?<!(?:агент|тестер|бот|робот)\\s)не\\s+(?:работа[ею]т|груз[ия]тся|загружа[ею]тся|открыва[ею]тся|" +
                    "появля[ею]тся|показыва[ею]т(?:ся)?|" +
                    "отобража[ею]тся|сохраня[ею]тся|обновля[ею]тся|отвеча[ею]т)(?!.*(?:/x|для\\s+тест|тестер))|" +
                    // Nouns made with "-mə".
                    "bölmə|ödəmə|yükləmə|izləmə|süzmə|idarəetmə|tənzimləmə|səhifələmə|çeşidləmə|" +
                    "больше\\s+ничего|ничего\\s+больше|unutma\\p{L}*|çəkinmə\\p{L}*|çekinme\\p{L}*|" +
                    "не\\s+(?:забы|забуд|стесня|спеш|пропус|бойт|волн|только)\\p{L}*)$OUT",
                RegexOption.IGNORE_CASE,
            )

        /** "Toxunma", "silme": the end of these words alone says nothing, as "name", "time" and "forma" end so too. */
        private const val VERBS =
            "aç|al|araştır|araşdır|bağla|bak|bas|başla|bax|çalıştır|çıx|çıxar|değiştir|dəyiş|dene|dokun|daxil\\s+ol|" +
                "doldur|düzenle|elle|et|gez|gir|git|göndər|gönder|işle|karış|karıştır|kullan|kur|oku|oluştur|oxu|" +
                "qarış|qoş|qur|saxla|sakla|sına|sil|sorgula|tıkla|toxun|uğra|uygula|ver|vur|yap|yarat|yaz|yoxla|yükle"

        /** Verbs of which "-ma" makes nothing but an order, wherever it stands: "toxunma /x", "/x-ə toxunmanı istəmirəm". */
        private const val PLAIN_ORDERS = "(?:toxun|dokun|değiştir|dəy|gir|elləş)m[aəe]\\p{L}{0,4}"

        /** Every word of refusing, however it is said. */
        private val NO =
            Regex(
                "$IN(?:do\\s+not|don't|dont|\\p{L}+n't|cannot|not|no|nobody|nothing|none|never|neither|nor|exclu\\p{L}*|" +
                    "except\\p{L}*|omit\\p{L}*|skip\\p{L}*|avoid\\p{L}*|ignor\\p{L}*|leave|leaving|left\\s+alone|" +
                    "untouched|refrain|prevent|stay\\s+(?:away|clear|out|off)|keep\\s+(?:away|clear|out|off)|" +
                    "keep\\s[^/]{0,30}\\s(?:out\\s+of|away|off)|hands\\s+off|off[ -]?limits|bypass|besides|blocked|" +
                    "restricted|confidential|(?:is|are)\\s+closed|" +
                    "closed(?=\\s+(?:pages?|sections?|areas?|parts?|addresses|urls?|paths?)$OUT)|bloklan\\p{L}*|" +
                    "məxfi\\p{L}*|gizli\\p{L}*|" +
                    "(?<!ilə\\s)bağlı(?:d[ıi]r\\p{L}*)?|приватн\\p{L}*|" +
                    "private|read-only|save\\s+for|stays?\\s+closed|instead\\s+of|rather\\s+than|steer\\s+clear|" +
                    "forget\\s+about|closed\\s+to|forbid\\p{L}*|prohibit\\p{L}*|banned|out\\s+of\\s+(?:scope|bounds)|" +
                    "outside\\s+(?:of|this|the\\s+(?:area|scope|test\\p{L}*))|apart\\s+from|other\\s+than|" +
                    "but(?=\\s+(?:not\\s+)?/)|without|" +
                    // Azerbaijani and Turkish; most orders not to do something end their clause.
                    "olma[zs]\\p{L}*|qadağa\\p{L}*|xaric\\p{L}*|başqa|istisna\\p{L}*|uzaq|yox(?:du|dur|dursa)?|deyil|" +
                    "heç|burax(?:ın)?|ötür(?:ün)?|kənar|qalsın|istəmirəm|yaxınlaşma|toxunulmaz\\p{L}*|bulaşma|kurcalama|" +
                    "görmezden|deyme|acma|\\p{L}{2,}m[aəe]y[aəe]s[ıiəe]n\\p{L}*|pas\\s+geç\\p{L}*|es\\s+geç\\p{L}*|" +
                    "boş\\s+ver|bırak|kalsın|atlayın|kapalı|girilmez|(?:edil|yapıl|test)\\p{L}*m[ei]\\p{L}*|" +
                    "etmiyor\\p{L}*|yasak\\p{L}*|hari[cç]\\p{L}*|dışı\\p{L}*|atla|uzak|değil|yok\\p{L}{0,3}|hiç\\p{L}*|" +
                    "sakın|asla|$PLAIN_ORDERS|\\p{L}{2,}m[aəe]y[ıiuü]n(?:[ıi]z)?|\\p{L}{2,}m[aəe]s[ıiuü]n(?:l[aəe]r)?|" +
                    "\\p{L}{2,}m[aəe]m[aəe]l[ıi]\\p{L}*|\\p{L}{2,}m[aəe]d[aəe]n|(?:yoxla|sına|toxun|edil|" +
                    "olun)\\p{L}{0,4}m[ıiuü]r|(?:$VERBS)m[ae](?=[\\s.!?)]*$)|\\p{L}{2,}mə(?=[\\s.!?)]*$)|не|нет|ни|" +
                    "никак\\p{L}*|никто|никогда|ничего|нельзя|запре[тщ]\\p{L}*|кроме|за\\s+исключением|исключ\\p{L}*|" +
                    "пропус[тк]\\p{L}*|избега\\p{L}*|игнор\\p{L}*|оставь\\p{L}*|подальше|обойди|обходи|вне|табу|" +
                    "воздерж\\p{L}*|минуй|закрыт\\p{L}*|забудь|вместо|помимо|прочь|без(?=\\s+/)|в\\s+покое)$OUT",
                RegexOption.IGNORE_CASE,
            )

        private val STATES =
            Regex(
                "$IN(?:(?:check|test|verif|confirm|validat|prov|find)\\p{L}*\\s(?:[^,;]{0,40}\\s)?(?:that|whether|if|" +
                    "why)|провер\\p{L}*,?\\s(?:[^,;]{0,40}\\s)?(?:что|почему)|yoxla\\p{L}*,?\\s(?:ki|niyə)|" +
                    "kontrol\\s+et\\p{L}*\\s(?:ki|neden))\\s+(?!(?:you|we|the\\s+(?:agent|tester)s?|ты|вы|sən|siz)$OUT)[\\p{L}/]",
                RegexOption.IGNORE_CASE,
            )

        /** Deeds that may be refused on a page that is asked for all the same. */
        private val NARROW =
            Regex(
                "$IN(?:delet\\p{L}*|remov\\p{L}*|pay\\p{L}*|buy\\p{L}*|purchas\\p{L}*|order\\p{L}*|check\\s+out|" +
                    "sil\\p{L}*|ödə\\p{L}*|öde\\p{L}*|al(?:ma|mayın)|sifariş\\p{L}*|sipariş\\p{L}*|satın|удал\\p{L}*|" +
                    "плати\\p{L}*|оплач\\p{L}*|покуп\\p{L}*|заказ\\p{L}*)$OUT",
                RegexOption.IGNORE_CASE,
            )
        private val ELSE = Regex("$IN(?:else|başqa|başka|остальн\\p{L}*|друг\\p{L}*)$OUT", RegexOption.IGNORE_CASE)
        private val ANYTHING = Regex("$IN(?:any\\p{L}*|nothing|heç|hiç\\p{L}*|ничего)$OUT", RegexOption.IGNORE_CASE)

        /** Words beside an order that name nothing. */
        private val NOTHING_NAMED =
            Regex(
                "$IN(?:any\\p{L}*|nothing|it|its|them|this|that|there|here|these|those|please|at|all|ever|the|a|an|page|" +
                    "pages|section|part|under|circumstances|is|are|was|be|to|on|in|of|you|and|but|or|so|just|then|alone|" +
                    "must|should|may|can|either|touch|open|test|testing|visit|go|enter|use|change|check|look|click|" +
                    "press|edit|modify|submit|write|type|add|create|save|do|does|want|allowed|need|make|sure|" +
                    "bura\\p{L}*|ora\\p{L}*|heç|nə\\p{L}*|bir|şey\\p{L}*|bunlar\\p{L}*|bunu|onu|ona|və|et|lütfən|lütfen|" +
                    "xahiş|edirəm|hiçbir|hiç|bölmə\\p{L}*|səhifə\\p{L}*|sayfa\\p{L}*|icazə|ehtiyac|gerek|izin|там|здесь|" +
                    "ничего|это|руками|их|его|её|туда|и|но|а|надо|нужно|стоит|следует|пожалуйста|меня\\p{L}*|" +
                    "измен\\p{L}*|трог\\p{L}*|каса\\p{L}*|открыва\\p{L}*|нажим\\p{L}*|сохран\\p{L}*|захо\\p{L}*|проверя\\p{L}*)$OUT",
                RegexOption.IGNORE_CASE,
            )
        private val NAMES = Regex("\\p{L}{2}")

        private val BACK =
            Regex(
                "$IN(?:it|them|there|here|that\\s+page|this\\s+page|ora\\p{L}*|ona|onu|onlar\\p{L}*|bura\\p{L}*|его|её|" +
                    "их|туда|там|здесь)$OUT",
                RegexOption.IGNORE_CASE,
            )

        /** "It does not need a login" says how the page is, not what to do. */
        private val SAYS_SO =
            Regex(
                "$IN(?:it|they|this|that|there)\\s+(?:does|do|is|are|has|have|will|did|was)(?:n't|\\s+(?:not|no))" +
                    "(?!\\s+(?:to\\s+be|allowed|part|in\\s+scope|for\\s+test))",
                RegexOption.IGNORE_CASE,
            )

        /** "Also /x", "/x either" after an order not to touch something. */
        private val SAME =
            Regex(
                "^[^\\p{L}\\p{N}/]{0,3}(?:also|and|likewise|same|the\\s+same|neither|həmçinin|eləcə|также|и|то\\s+же|" +
                    "ayrıca|aynı)$OUT|$IN(?:either|too|də|da|de|тоже)[\\s.!]*$",
                RegexOption.IGNORE_CASE,
            )

        private val STARTS =
            Regex(
                "^[^\\p{L}\\p{N}/]{0,4}(?:(?:please|also|then|first|now|just|only|and|but|so|let's|you\\s+(?:can|should|" +
                    "may|must))\\s+){0,3}" +
                    "(?:test|check|try|look|open|visit|only|just|focus|cover|explore|start|begin|go|use|work|fill|make|" +
                    "create|verify|see|только|yalnız|sadece)$OUT",
                RegexOption.IGNORE_CASE,
            )

        /** Orders to go somewhere that are clear wherever they stand. */
        private val GOES =
            Regex(
                "$IN(?:yes|ok|bax|baxın|sına|sınayın|aç|açın|yoxla|yoxlayın|yoxlasın|test\\s+e[td]\\p{L}*|bəli|hə|olar|" +
                    "incele|kontrol\\s+et\\p{L}*|evet|провер\\p{L}*|протест\\p{L}*|тестиру\\p{L}*|тестировать|" +
                    "посмотр\\p{L}*|открой\\p{L}*|созда\\p{L}*|да)$OUT",
                RegexOption.IGNORE_CASE,
            )
        private val ENDS_LIST =
            Regex(
                "$IN(?:test|tests|testing|check|try|open|visit|focus|cover|explore|start|begin|use|work|area|scope|fine|" +
                    "раздел|bölmə|alan)$OUT",
                RegexOption.IGNORE_CASE,
            )

        /** [text] without what only sounds like refusing, every address one plain mark: "/test" and "skip.example" order nothing. */
        private fun plainly(text: String): String = MEANT_WELL.replace(PATH.replace(LINK.replace(text, ADDRESS), ADDRESS), " ")

        /** Reads [text], written for the site of [target], whose addresses may stand there without their scheme. */
        fun of(
            text: String,
            target: URI,
        ): Instructions {
            val host = Regex("(?<![\\p{L}\\p{N}/.@_-])${Regex.escape(target.rawAuthority.orEmpty())}(?=/)", RegexOption.IGNORE_CASE)
            val said =
                APOSTROPHE.replace(text, "'").let { if (target.rawAuthority == null) it else host.replace(it, "${target.scheme}://$0") }
            val wishes = mutableListOf<String>()
            val forbidden = mutableListOf<String>()
            var heading = false
            for (line in said.lines().filter(String::isNotBlank)) {
                // Everything below "Do not touch:" belongs to it, until a line asks to go somewhere.
                if (heading && !endsList(line)) {
                    forbidden += line
                    continue
                }
                heading = false
                var before: String? = null
                for (sentence in line.split(SENTENCE_END)) {
                    if (before != null && forbidden.lastOrNull()?.let(before::endsWith) == true && SAME.containsMatchIn(sentence)) {
                        forbidden += sentence
                    } else {
                        read(sentence, before, wishes, forbidden)
                    }
                    before = sentence
                }
                heading = isHeading(before.orEmpty())
            }
            return Instructions(wishes, forbidden)
        }

        private val APOSTROPHE = Regex("[‘’´]|(?<=\\p{L})`(?=\\p{L})")

        /** "Do not touch:", "Do not touch these pages", "Do not touch: /a,": the lines below go on with it. */
        private fun isHeading(sentence: String): Boolean {
            val clauses = clausesOf(sentence)
            if (clauses.none { it.refuses }) return false
            return sentence.trimEnd().last() in ":," || clauses.none { it.address || it.goes || it.aboutElse }
        }

        /** An item stays in the list whatever it says of its page ("- /orders/new (create an order)"). */
        private fun endsList(line: String): Boolean {
            val plain = plainly(line)
            if (ITEM.containsMatchIn(line) && ADDRESS !in plain) return false
            val order = (ENDS_LIST.find(plain) ?: GOES.find(plain))?.range?.first ?: return false
            return NO.find(plain) == null && (ADDRESS !in plain || order < plain.indexOf(ADDRESS))
        }

        private fun read(
            sentence: String,
            before: String?,
            wishes: MutableList<String>,
            forbidden: MutableList<String>,
        ) {
            val clauses = clausesOf(sentence)
            if (clauses.none { it.refuses }) {
                wishes += sentence
                return
            }
            clauses.forEachIndexed { at, clause ->
                if (clause.address) {
                    if (isAsked(clauses, at)) wishes += clause.text else forbidden += clause.text
                } else if (!clause.refuses && !clause.states && clauses.take(at).none { it.refuses && !it.address }) {
                    wishes += clause.text
                }
            }
            if (before == null || clauses.any { it.address } || clauses.none { it.pointsBack }) return
            // "Test /labels. Do not delete anything there." still asks for the page.
            if (clausesOf(before).any { it.goes } && clauses.filter { it.refuses }.all { it.aboutElse }) return
            forbidden += before
            wishes -= clausesOf(before).map { it.text }.toSet() + before
        }

        /** Whether the clause at [at], whose sentence refuses something, clearly asks for its address. */
        private fun isAsked(
            clauses: List<Clause>,
            at: Int,
        ): Boolean {
            val clause = clauses[at]
            if (clause.refuses || clauses.take(at).lastOrNull()?.goesOn == true) return false
            if (clauses.any { it.refuses && !it.aboutElse }) return false
            if (clause.goes) return true
            if (clause.states) return false
            // "Test /a, /b, not /c" and "/a, /b yoxla, /c yox": a bare address goes with the order beside it.
            val last = clauses.take(at).lastOrNull { it.refuses || it.goes }
            val next = clauses.drop(at + 1).firstOrNull { it.refuses || it.goes }
            if (last != null) return last.goes
            // "/a, /b yoxla" asks for both; a bare address beside any refusal is left alone.
            return next?.goes == true && next.address
        }

        /** [sentence] in parts that together are all of it; what separates two stands at the start of the second. */
        private fun clausesOf(sentence: String): List<Clause> {
            val hidden = PATH.replace(LINK.replace(sentence) { "x".repeat(it.value.length) }) { "x".repeat(it.value.length) }
            val cuts = CLAUSE.findAll(hidden).map { it.range.first }.filter { it > 0 }
            return (listOf(0) + cuts + sentence.length).distinct().zipWithNext { from, to -> Clause(sentence.substring(from, to)) }
        }

        fun addresses(
            texts: List<String>,
            target: URI,
        ): Set<URI> {
            val site = SiteOrigin.of(target)
            val whole =
                texts
                    .flatMap { LINK.findAll(it) }
                    .mapNotNull { link -> runCatching { URI(link.value.trimEnd(*AFTER)) }.getOrNull() }
                    .filter(site::contains)
            val paths =
                texts
                    .flatMap { PATH.findAll(LINK.replace(it, " ")) }
                    .map { it.value.trimEnd(*AFTER) }
                    .flatMap(::withoutEnding)
                    .mapNotNull { UrlPatterns.resolve(target, it) }
            return (whole + paths).toSet()
        }

        /** "/users-ə toxunma" means "/users"; where the ending may be a part of the address, as in "/sign-in", both count. */
        private fun withoutEnding(path: String): List<String> {
            val ending = ENDING.find(path) ?: return listOf(path)
            val bare = path.take(ending.range.first)
            return if (ending.value.any { it.code > 127 }) listOf(bare) else listOf(path, bare)
        }

        private val ENDING =
            Regex("-(?:n?[ıiuü]n?|[yn]?[aəe]|n?d[aəe]n?)$", RegexOption.IGNORE_CASE)

        fun words(texts: List<String>): Set<String> =
            texts.flatMapTo(LinkedHashSet()) { Keywords.of(PATH.replace(LINK.replace(it, " "), " ")) }
    }
}
