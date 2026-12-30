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

package az.petek.explorer

import az.petek.browser.domain.BrowserEngineConfig
import az.petek.browser.infrastructure.PlaywrightBrowserEngine
import az.petek.core.ids.UuidV7IdGenerator
import az.petek.core.security.TargetPolicy
import az.petek.core.sqlite.SqliteDatabase
import az.petek.core.time.SystemHarnessClock
import az.petek.evidence.infrastructure.FileSystemArtifactStore
import az.petek.explorer.application.ExploreSiteUseCase
import az.petek.explorer.domain.ExplorationBudget
import az.petek.explorer.domain.ExplorationPhase
import az.petek.explorer.domain.ExplorationRequest
import az.petek.explorer.domain.ExplorationStatus
import az.petek.explorer.domain.GateMaps
import az.petek.explorer.domain.SiteKind
import az.petek.explorer.domain.SiteKinds
import az.petek.explorer.domain.SiteModel
import az.petek.explorer.infrastructure.SqliteExplorationRepository
import az.petek.llm.testing.ScriptedLlmClient
import com.sun.net.httpserver.HttpServer
import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * One small shop in English, Azerbaijani, Russian and Turkish in a real Chromium. Its addresses and field names say
 * nothing (`/gamma`, `f1`), so only the words tell what is what: the explorer must learn the same site from each, and must
 * not open the links that sign out, delete or cancel.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FourLanguagesSiteIntegrationTest {
    private class Words(
        val shop: String,
        val cart: String,
        val signUp: String,
        val signIn: String,
        val name: String,
        val mail: String,
        val phone: String,
        val password: String,
        val account: String,
        val forgot: String,
        val dangerous: List<String>,
    )

    private val languages =
        mapOf(
            "en" to
                Words(
                    "Products",
                    "Cart",
                    "Sign up",
                    "Sign in",
                    "Full name",
                    "E-mail",
                    "Phone",
                    "Password",
                    "Username",
                    "Forgot password?",
                    listOf("Sign out", "Delete account", "Unsubscribe"),
                ),
            "az" to
                Words(
                    "Məhsullar",
                    "Səbət",
                    "Qeydiyyatdan keç",
                    "Daxil ol",
                    "Ad soyad",
                    "E-poçt",
                    "Telefon",
                    "Şifrə",
                    "İstifadəçi adı",
                    "Şifrəni unutmusunuz?",
                    listOf("Hesabdan çıx", "Hesabı sil", "Sifarişi ləğv et"),
                ),
            "ru" to
                Words(
                    "Товары",
                    "Корзина",
                    "Зарегистрироваться",
                    "Войти",
                    "Имя",
                    "Эл. почта",
                    "Телефон",
                    "Пароль",
                    "Логин",
                    "Забыли пароль?",
                    listOf("Выход", "Удалить аккаунт", "Отменить заказ"),
                ),
            "tr" to
                Words(
                    "Ürünler",
                    "Sepetim",
                    "Üye ol",
                    "Giriş yap",
                    "İsim",
                    "E-posta",
                    "Cep telefonu",
                    "Şifre",
                    "Kullanıcı adı",
                    "Şifremi unuttum",
                    listOf("Çıkış yap", "Hesabı kaldır", "Siparişi iptal et"),
                ),
        )

    private val asked: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val clock = SystemHarnessClock()
    private val engine = PlaywrightBrowserEngine(clock)
    private val llm =
        ScriptedLlmClient {
            buildJsonObject {
                put("purpose", "A page")
                putJsonArray("actions") {}
                putJsonArray("unknowns") {}
            }
        }

    @TempDir
    lateinit var dir: Path

    private fun site(
        language: String,
        words: Words,
    ): HttpServer {
        val menu =
            listOf("/alfa" to words.shop, "/beta" to words.cart, "/gamma" to words.signUp, "/delta" to words.signIn)
                .plus(words.dangerous.mapIndexed { at, text -> DANGEROUS[at] to text })
                .joinToString("") { (to, text) -> "<a href='$to'>$text</a> " }

        // Labels in capitals by the style sheet, as many sites write them.
        fun field(
            at: Int,
            label: String,
            type: String = "text",
        ) = "<p><label for=f$at style='text-transform:uppercase'>$label</label> <input id=f$at name=f$at type=$type required>"

        fun page(
            title: String,
            body: String = "",
        ) = "<!doctype html><html lang=$language><title>$title</title><nav>$menu</nav><h1>$title</h1>$body</html>"
        val joining = listOf(words.name, words.mail, words.phone).mapIndexed { at, label -> field(at, label) }.joinToString("")
        val pages =
            mapOf(
                "/" to page(words.shop),
                "/alfa" to page(words.shop),
                "/beta" to page(words.cart),
                "/gamma" to
                    page(
                        words.signUp,
                        "<form method=post action=/kappa>$joining${field(
                            3,
                            words.password,
                            "password",
                        )}<button>${words.signUp}</button></form>",
                    ),
                "/delta" to
                    page(
                        words.signIn,
                        "<form method=post action=/lambda>${field(4, words.account)}${field(5, words.password, "password")}" +
                            "<button>${words.signIn}</button></form><p>${words.forgot}",
                    ).replace("<title>${words.signIn}", "<title>${words.signIn} - ${words.forgot}"),
            )
        return HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
            createContext("/") { exchange ->
                asked += "$language ${exchange.requestURI.path}"
                val body = pages[exchange.requestURI.path]?.toByteArray()
                exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                exchange.sendResponseHeaders(if (body == null) 404 else 200, body?.size?.toLong() ?: -1)
                body?.let(exchange.responseBody::write)
                exchange.close()
            }
            start()
        }
    }

    @AfterAll
    fun stop() = runBlocking { engine.stop() }

    /** What the explorer learned, with nothing of the language in it. */
    private data class Learned(
        val kind: SiteKind,
        val register: Map<String, String>,
        val login: Map<String, String>,
        val forgotPassword: Boolean,
        val pages: Set<String>,
    )

    private fun learned(model: SiteModel): Learned {
        val gate = GateMaps.of(model)
        return Learned(
            SiteKinds.of(model).kind,
            gate.register.shouldNotBeNull().selectors,
            gate.login.shouldNotBeNull().selectors,
            gate.forgotPassword,
            model.pages.map { it.urlPattern }.toSet(),
        )
    }

    @Test
    fun `the same site is learned from each of the four languages and no dangerous link is opened`() =
        runBlocking<Unit> {
            val sessions = engine.start(BrowserEngineConfig())
            val found =
                languages.mapValues { (language, words) ->
                    val server = site(language, words)
                    try {
                        SqliteDatabase.open(dir.resolve("$language.db")).use { db ->
                            val explorer =
                                ExploreSiteUseCase(
                                    sessions,
                                    llm,
                                    FileSystemArtifactStore(dir.resolve("evidence-$language")),
                                    SqliteExplorationRepository(db),
                                    clock,
                                    UuidV7IdGenerator(),
                                    TargetPolicy(emptySet(), allowProduction = false),
                                )
                            val result =
                                explorer.execute(
                                    ExplorationRequest(
                                        target = URI("http://127.0.0.1:${server.address.port}"),
                                        budget = ExplorationBudget(maxPages = 8, maxMinutes = 2),
                                        phases = setOf(ExplorationPhase.ANONYMOUS),
                                    ),
                                )
                            result.record.status shouldBe ExplorationStatus.COMPLETED
                            withClue(language) { learned(result.model) }
                        }
                    } finally {
                        server.stop(0)
                    }
                }

            val english = found.getValue("en")
            english.kind shouldBe SiteKind.SHOP
            english.register.keys shouldBe
                setOf("register.name", "register.email", "register.phone", "register.password", "register.submit")
            english.login.keys shouldBe setOf("login.email", "login.password", "login.submit")
            english.forgotPassword shouldBe true
            english.pages shouldBe setOf("/", "/alfa", "/beta", "/gamma", "/delta")
            for ((language, same) in found) {
                withClue(language) {
                    // A button without an id is found by its own words, so only that selector may differ.
                    same.copy(register = same.register - "register.submit", login = same.login - "login.submit") shouldBe
                        english.copy(register = english.register - "register.submit", login = english.login - "login.submit")
                    same.register.keys shouldBe english.register.keys
                    same.login.keys shouldBe english.login.keys
                }
            }
            asked.filter { address -> (DANGEROUS + listOf("/kappa", "/lambda")).any { it in address } } shouldBe emptyList()
        }

    private companion object {
        val DANGEROUS = listOf("/rho", "/sigma", "/tau")
    }
}
