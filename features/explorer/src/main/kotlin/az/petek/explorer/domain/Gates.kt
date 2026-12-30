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

import az.petek.campaign.domain.Tenant

/**
 * What kind of site the explorer walked (docs/PLAN.md Faza 17, `LINK_ONLY_SWARM.md` §0 point 2): a shop, a news site,
 * a showcase and a sign-in system are tested differently, so the kind picks the bug cards (Faza 19).
 */
enum class SiteKind {
    SHOP,
    NEWS,
    SHOWCASE,
    SIGN_IN_SYSTEM,
    OTHER,
}

/** The kind and why: the words or the shape of the anonymous pages that decided it. */
data class SiteKindVerdict(
    val kind: SiteKind,
    val reason: String,
)

/**
 * Decides the kind from what an anonymous visitor saw ([visitorPages]), by code: page titles, purposes, addresses, test
 * ids, form purposes and the names of the actions on those pages. What signed-in roles saw inside does not count: an
 * internal portal whose admin pages list products and orders is still a sign-in system. Shop and news words win when
 * they are there; a site whose pages are mostly its gate (sign-in, sign-up, verification) is a sign-in system; a site
 * with content pages and no gate is a showcase.
 */
object SiteKinds {
    private val SHOP_WORDS =
        listOf(
            "cart",
            "basket",
            "checkout",
            "product",
            "shop",
            "coupon",
            "səbət",
            "sifariş",
            "məhsul",
            "mağaza",
            "kupon",
            "корзин",
            "заказ",
            "товар",
            "магазин",
            "купон",
            "sepet",
            "sipariş",
            "ürün",
        )
    private val NEWS_WORDS =
        listOf(
            "news",
            "article",
            "blog",
            "comment",
            "editorial",
            "xəbər",
            "məqalə",
            "şərh",
            "manşet",
            "yazılar",
            "новост",
            "статья",
            "статьи",
            "блог",
            "комментар",
            "haber",
            "makale",
            "yorum",
        )

    /** These stand inside other words too: "qurun" (set up), "istiyorum" (I want). */
    private val ONLY_FIRST = setOf("ürün", "yorum")

    private fun stands(
        word: String,
        text: String,
    ): Boolean {
        val folded = Keywords.fold(word)
        return if (word in ONLY_FIRST) Regex("(?<!\\p{L})$folded").containsMatchIn(text) else folded in text
    }

    fun of(model: SiteModel): SiteKindVerdict {
        val text = words(model)
        val shop = SHOP_WORDS.filter { stands(it, text) }
        val news = NEWS_WORDS.filter { stands(it, text) }
        if (shop.size >= 2 && shop.size >= news.size) return SiteKindVerdict(SiteKind.SHOP, "shop words: ${shop.joinToString()}")
        if (news.size >= 2) return SiteKindVerdict(SiteKind.NEWS, "news words: ${news.joinToString()}")
        val gates = GateMaps.of(model)
        val content = contentPages(model)
        if ((gates.register != null || gates.login != null) && content.isEmpty()) {
            return SiteKindVerdict(SiteKind.SIGN_IN_SYSTEM, "an anonymous visitor sees only the sign-in and sign-up pages")
        }
        if (gates.register == null && gates.login == null && content.isNotEmpty()) {
            return SiteKindVerdict(SiteKind.SHOWCASE, "${content.size} content pages and no sign-in")
        }
        if (gates.register != null || gates.login != null) {
            return SiteKindVerdict(SiteKind.SIGN_IN_SYSTEM, "a sign-in gate in front of ${content.size} public pages")
        }
        return SiteKindVerdict(SiteKind.OTHER, "nothing typical of a shop, news site, showcase or sign-in system")
    }

    /**
     * The pages the anonymous crawl reached: what a visitor sees, the kind's and the gate's only source (Faza 17). A
     * model without an anonymous crawl has only what signed-in roles saw, so all of its pages stand in for it.
     */
    fun visitorPages(model: SiteModel): List<PageModel> {
        val visitor = model.roles.filter { it.anonymous }
        if (visitor.isEmpty()) return model.pages
        val ids = visitor.flatMapTo(HashSet()) { it.pageIds }
        val names = visitor.mapTo(HashSet()) { it.name }
        return model.pages.filter { page -> page.id in ids || page.reachableBy.any { it in names } }
    }

    /** The actions on [visitorPages] a visitor was offered (all of them on a model without an anonymous crawl). */
    fun visitorActions(model: SiteModel): List<ActionModel> {
        val names = model.roles.filter { it.anonymous }.mapTo(HashSet()) { it.name }
        val pages = visitorPages(model).mapTo(HashSet()) { it.id }
        return model.actions.filter { action ->
            action.pageId in pages && (names.isEmpty() || action.allowedRoles.any { it in names })
        }
    }

    /** Pages an anonymous visitor reached that are not part of the gate; none when there was no anonymous crawl. */
    internal fun contentPages(model: SiteModel): List<PageModel> =
        if (model.roles.none { it.anonymous }) emptyList() else visitorPages(model).filterNot(GateMaps::isGatePage)

    private fun words(model: SiteModel): String =
        buildList {
            visitorPages(model).forEach { page ->
                add(page.title)
                add(page.purpose)
                add(page.urlPattern)
                addAll(page.testIds)
                page.forms.forEach { add(it.purpose) }
            }
            visitorActions(model).forEach { add(it.name) }
        }.joinToString(" ").let(Keywords::readable).let(Keywords::fold)
}

/** How a tester proves who they are after signing up, as far as the anonymous pages show. */
enum class OtpKind { EMAIL_CODE, EMAIL_LINK, SMS, NOT_SEEN }

/** Why the gate cannot be passed by code, said honestly instead of retrying (`LINK_ONLY_SWARM.md` §7). */
enum class GateBlocker {
    /** A CAPTCHA is on the sign-up or sign-in form. */
    CAPTCHA,

    /** Neither a sign-up nor a sign-in form was found. */
    NO_GATE,

    /** The sign-up form asks for an invitation or company code the testers do not have. */
    INVITE_ONLY,

    /** There is a sign-in form but no sign-up: testers need the owner's accounts. */
    NO_SIGN_UP,
}

/**
 * One form of the gate, mapped onto the profile's selector keys (`register.email`, `login.password`, …) so the
 * default `sign_up` and `login` flows pass it by code. [unmapped] are required fields no key covers.
 */
data class GateForm(
    val path: String,
    val selectors: Map<String, String>,
    val unmapped: List<String>,
)

/**
 * The gate of the site (Faza 17 "Qapının xəritəsi"): sign-up, sign-in, whether a visitor sees anything, the kind of
 * verification, password reset, CAPTCHA and invitations. Learned once from the explorer's model; testers then pass it
 * by code through [profilePaths] and [profileSelectors] (Faza 18).
 */
data class GateMap(
    val register: GateForm?,
    val login: GateForm?,
    val guest: Boolean,
    val otp: OtpKind,
    val forgotPassword: Boolean,
    val captcha: Boolean,
    val invite: Boolean,
) {
    /** Why testers cannot get in by code; empty when the gate is open. */
    val blockers: List<GateBlocker>
        get() =
            buildList {
                if (captcha) add(GateBlocker.CAPTCHA)
                if (register == null && login == null) add(GateBlocker.NO_GATE)
                if (register != null && invite) add(GateBlocker.INVITE_ONLY)
                if (register == null && login != null) add(GateBlocker.NO_SIGN_UP)
            }

    /** The profile's path keys for the gate pages (`register`, `login`). */
    val profilePaths: Map<String, String>
        get() = listOfNotNull(register?.let { "register" to it.path }, login?.let { "login" to it.path }).toMap()

    /** The profile's selector keys for the gate forms. */
    val profileSelectors: Map<String, String> get() = register?.selectors.orEmpty() + login?.selectors.orEmpty()
}

/**
 * How the explorer saw one join a company on the site: the pages with a form taking an invitation or company code
 * ([joinPages]) and the actions a signed-in role hands them out with ([issuedBy], action ids).
 */
data class CompanyWay(
    val joinPages: List<String>,
    val issuedBy: List<String>,
)

/** Builds the [GateMap] from a site model, by code. */
object GateMaps {
    private const val VERIFIES = "verify|confirm|otp|təsdiq|tesdiq|подтвержд|podtver|doğrula|dogrula"
    private val VERIFY_PATH = Regex(VERIFIES, RegexOption.IGNORE_CASE)
    private val GATE_PATH =
        Regex(
            "login|sign-?in|sign-?up|register|registration|forgot|reset|password|" +
                "giriş|giris|daxil|qeydiyyat|вход|войти|регистрац|пароль|" +
                "vhod|registraci|kayıt-?ol|kayit-?ol|kaydol|uye-?ol|oturum|sifre|şifrə|şifre|" + VERIFIES,
            RegexOption.IGNORE_CASE,
        )
    private val FORGOT = Regex("forgot|reset|recover|unutdum|unutmu|bərpa|berpa|забыли|забыл|восстанов|unuttu", RegexOption.IGNORE_CASE)
    private val CAPTCHA = Regex("(?i)(captcha|recaptcha|hcaptcha|turnstile)")
    private val INVITE =
        Regex(
            "invite|invitation|company.?code|join.?code|dəvət|devet|şirkət kodu|приглаш|код компании|davet|şirket kodu",
            RegexOption.IGNORE_CASE,
        )
    private val CODE_FIELD = Regex("(code|otp|token|verification.?code|kod|код)", RegexOption.IGNORE_CASE)

    /**
     * The site's own way into a company, as the explorer saw it (Faza 25.1): pages with a form to join by invitation or
     * company code, and the operations a signed-in role hands those out with. Null unless both were seen: a join form
     * alone does not say who gives the code, and an invitation feature alone does not say how one joins with it.
     */
    fun companyWay(model: SiteModel): CompanyWay? {
        val join = joinPages(model)
        val issued =
            model.actions.filter { action ->
                action.allowedRoles.any { it != SiteModelAccumulator.ANONYMOUS } &&
                    INVITE.containsMatchIn("${action.name} ${action.httpPath.orEmpty()} ${action.selector}")
            }
        return if (join.isEmpty() || issued.isEmpty()) null else CompanyWay(join, issued.map { it.id })
    }

    /**
     * The pages with a form to join a company by invitation or company code: what even a visitor sees of a site with
     * companies. Before any test company is made for the explorer, the site must show one (Faza 25.1).
     */
    fun joinPages(model: SiteModel): List<String> =
        model.pages
            .filter { page ->
                page.forms.any { form ->
                    form.fields.any { INVITE.containsMatchIn("${it.name} ${it.label} ${it.testId.orEmpty()}") }
                }
            }.map { it.urlPattern }
            .distinct()

    /**
     * Whether a draft is for a site with companies (Faza 25.1): the owner's word when given (the target profile's
     * `tenant`); else companies only when the explorer saw the site's own [companyWay] and the test API can seed the
     * test company such a draft's setup needs. A test API alone says nothing about the site's gate: it is for oracle
     * checks and teardown.
     */
    fun tenantFor(
        model: SiteModel,
        owner: Tenant?,
        testApi: Boolean,
    ): Tenant = owner ?: if (testApi && companyWay(model) != null) Tenant.COMPANY else Tenant.NONE

    fun isGatePage(page: PageModel): Boolean =
        GATE_PATH.containsMatchIn(Keywords.readable(page.urlPattern)) ||
            page.forms.any { it.kind == ActionKind.LOGIN || it.kind == ActionKind.REGISTER }

    /**
     * The gate as a visitor meets it ([SiteKinds.visitorPages]): a form a signed-in role saw inside (an admin's "add
     * user") is never taken for the site's sign-up.
     */
    fun of(model: SiteModel): GateMap {
        val pages = SiteKinds.visitorPages(model).filter { UrlPatterns.ID !in it.urlPattern }
        val registerPage = pages.firstOrNull { page -> page.forms.any { it.kind == ActionKind.REGISTER } }
        val loginPage = pages.firstOrNull { page -> page.forms.any { it.kind == ActionKind.LOGIN } }
        val registerForm = registerPage?.forms?.first { it.kind == ActionKind.REGISTER }
        val loginForm = loginPage?.forms?.first { it.kind == ActionKind.LOGIN }
        val allFields = pages.flatMap { page -> page.forms.flatMap { it.fields } }
        val text = pages.joinToString(" ") { "${it.urlPattern} ${it.title} ${it.purpose} ${it.testIds.joinToString(" ")}" }
        return GateMap(
            register = registerPage?.let { page -> registerForm?.let { gateForm(page, it, REGISTER) } },
            login = loginPage?.let { page -> loginForm?.let { gateForm(page, it, LOGIN) } },
            guest = SiteKinds.contentPages(model).isNotEmpty(),
            otp = otpOf(pages),
            forgotPassword = FORGOT.containsMatchIn(text) || SiteKinds.visitorActions(model).any { FORGOT.containsMatchIn(it.name) },
            captcha =
                CAPTCHA.containsMatchIn(text) ||
                    allFields.any { CAPTCHA.containsMatchIn(it.name) || CAPTCHA.containsMatchIn(it.testId.orEmpty()) },
            invite =
                registerForm?.fields?.any {
                    it.required && (
                        INVITE.containsMatchIn(
                            it.name,
                        ) || INVITE.containsMatchIn(it.label)
                    )
                } == true ||
                    (registerForm == null && INVITE.containsMatchIn(text)),
        )
    }

    private fun otpOf(pages: List<PageModel>): OtpKind {
        val verify =
            pages.filter {
                VERIFY_PATH.containsMatchIn(Keywords.readable(it.urlPattern))
            }
        val fields = verify.flatMap { page -> page.forms.flatMap { it.fields } }
        return when {
            fields.any { it.type == "tel" || it.name.contains("phone", ignoreCase = true) } -> OtpKind.SMS
            fields.any { CODE_FIELD.matches(it.name) } -> OtpKind.EMAIL_CODE
            verify.any { it.urlPattern.contains("token", ignoreCase = true) } -> OtpKind.EMAIL_LINK
            else -> OtpKind.NOT_SEEN
        }
    }

    /** Maps [form]'s fields onto `<prefix>.<key>` selector keys; required fields no key covers stay [GateForm.unmapped]. */
    private fun gateForm(
        page: PageModel,
        form: FormModel,
        prefix: String,
    ): GateForm {
        val selectors = linkedMapOf<String, String>()
        val unmapped = mutableListOf<String>()
        var passwords = 0
        form.fields.forEach { field ->
            val name = Keywords.fold("${field.name} ${field.testId.orEmpty()} ${field.label}")
            val key =
                when {
                    field.type == "password" -> if (passwords++ == 0) "password" else "confirm_password".takeIf { prefix == REGISTER }

                    field.type == "email" || MAIL_NAMES.any { it in name } -> "email"

                    prefix == LOGIN && ACCOUNT_NAMES.any { it in name } -> "email"

                    field.type == "tel" || PHONE_NAMES.any { it in name } -> "phone".takeIf { prefix == REGISTER }

                    field.type == "checkbox" && field.required -> "terms".takeIf { prefix == REGISTER }

                    prefix == REGISTER &&
                        (
                            PERSON_NAMES.any { it in name } || Keywords.fold(
                                field.name,
                            ) == "ad" || Keywords.fold(field.label) in OWN_NAMES
                        ) -> "name"

                    else -> null
                }
            when {
                key != null && "$prefix.$key" !in selectors -> selectors["$prefix.$key"] = field.selector
                field.required -> unmapped += field.name.ifBlank { field.label }
            }
        }
        form.submitSelector?.let { selectors["$prefix.submit"] = it }
        return GateForm(page.urlPattern, selectors, unmapped)
    }

    /** Parts of what the fields of a gate are called, [Keywords.fold]ed; a postcode ("почтовый индекс", "posta kodu") is no mail. */
    private val MAIL_NAMES = names("mail", "poçt", "почта", "почты", "e-posta", "eposta", "e posta")
    private val ACCOUNT_NAMES = names("user", "login", "istifadəçi", "логин", "пользовател", "kullanıcı")
    private val PHONE_NAMES = names("phone", "telefon", "телефон")
    private val PERSON_NAMES = names("name", "ad soyad", "adınız", "фио")

    /** Labels that ask for a person's name when they say nothing else: "Имя пользователя" is a user name. */
    private val OWN_NAMES = names("ad", "имя", "ваше имя", "имя и фамилия", "isim", "isminiz")

    private fun names(vararg words: String): Set<String> = words.map(Keywords::fold).toSet()

    private const val REGISTER = "register"
    private const val LOGIN = "login"
}
