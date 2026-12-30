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

package az.petek.architecture

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.declaration.KoFileDeclaration
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import org.junit.jupiter.api.Test
import kotlin.io.path.Path
import kotlin.io.path.div
import kotlin.io.path.exists

/**
 * Mistakes a machine can see, checked on every build, so no reviewer has to look for them. A mistake a review found and
 * that has a shape gets its rule here (docs/CODE_REVIEW.md, "Lessons").
 */
class CodeRulesTest {
    private val files: List<KoFileDeclaration> = Konsist.scopeFromProduction().files

    @Test
    fun `nothing blocks a thread, escapes its scope or prints past the log`() {
        // LoggingSetup says on the console that there is no log.
        found(files.filterNot { it.nameWithExtension == "LoggingSetup.kt" }, FORBIDDEN).shouldBeEmpty()
    }

    @Test
    fun `use cases and rules suspend, they never block their caller`() {
        found(files.filter { ".domain" in it.packageName() || ".application" in it.packageName() }, BLOCKING).shouldBeEmpty()
    }

    @Test
    fun `a pattern does not use word boundaries where they mean nothing`() {
        found(files.filterNot { it.nameWithExtension in OLD_PATTERNS }, ASCII_ONLY).shouldBeEmpty()
    }

    @Test
    fun `a pattern of the bundled scripts does not either`() {
        val root = generateSequence(Path("").toAbsolutePath()) { it.parent }.first { (it / "settings.gradle.kts").exists() }
        val scripts =
            root
                .toFile()
                .walkTopDown()
                .onEnter { it.name !in NOT_SOURCES }
                .filter { it.extension == "js" && "src/main/resources" in it.invariantSeparatorsPath }
                .toList()
        scripts.shouldNotBeEmpty()
        scripts
            .flatMap { file -> file.readLines().withIndex().map { (at, line) -> Triple(file.name, at + 1, line.trim()) } }
            .filter { (_, _, line) -> flaggedInScript(line) }
            .shouldBeEmpty()
    }

    @Test
    fun `the rule for scripts sees a pattern and leaves the words beside it`() {
        listOf(
            "/^(total|итого)\\b/i.test(x)",
            "const A = /\\bинн\\b/;",
            "new RegExp('^итого\\\\b', 'i')",
        ).filterNot(::flaggedInScript).shouldBeEmpty()
        listOf(
            "/^(total|итого)(?!\\p{L})/iu.test(x)",
            "/\\btotal\\b/.test(x) || x === 'итого'",
            "// \\bитого",
        ).filter(::flaggedInScript).shouldBeEmpty()
    }

    /** A line of a script holds texts and patterns in turn, so each pattern is looked at by itself. */
    private fun flaggedInScript(line: String): Boolean =
        !line.startsWith("//") && SCRIPT_PATTERN.findAll(line).any { ASCII_ONLY.containsMatchIn(it.value) }

    @Test
    fun `a file does not become large, and one that is already grows no further`() {
        files
            .map {
                it.nameWithExtension to
                    it.text
                        .trimEnd()
                        .lines()
                        .size
            }.filter { (name, lines) -> lines > (LARGE_ALREADY[name] ?: MOST_LINES) }
            .shouldBeEmpty()
    }

    @Test
    fun `the pattern rule sees what it is for and leaves the rest`() {
        fun flagged(line: String) = ASCII_ONLY.containsMatchIn(line)
        listOf(
            """"\\bинн\\b"""",
            """"say[ıi]?\\b"""",
            """"(?im)^\\W*(loading|загрузка)"""",
            """"\\b(?:azn|usd|руб|tl)\\b"""",
            """"(?:qiymət|price)\\b"""",
            """"(?:(?:руб|tl)|azn)\\b"""",
            """"\\b[a-zə]+"""",
            """"\\b(?:azn|(?:руб|tl))"""",
            """"\\b(?:(?:azn|usd)|tl|руб)"""",
        ).filterNot(::flagged).shouldBeEmpty()
        listOf(
            """"\\bfin\\b|vöen"""",
            """"(?<!\\p{L})инн(?!\\p{L})"""",
            """"^\\W+$"""",
            """"(ə|a) (?:fin)\\b"""",
            """listOf("\\w+", "şəhər")""",
        ).filter(::flagged).shouldBeEmpty()
    }

    private fun found(
        where: List<KoFileDeclaration>,
        what: Regex,
    ): List<String> =
        where.flatMap { file ->
            file.text
                .lines()
                .withIndex()
                .filterNot { (_, line) -> line.trimStart().startsWith("*") || line.trimStart().startsWith("//") }
                .filter { (_, line) -> what.containsMatchIn(line) }
                .map { (at, line) -> "${file.nameWithExtension}:${at + 1}: ${line.trim()}" }
        }

    private fun KoFileDeclaration.packageName(): String = packagee?.name.orEmpty()

    private companion object {
        val FORBIDDEN =
            Regex("""\bGlobalScope\b|Dispatchers\.Unconfined|\bThread\.sleep\(|\.printStackTrace\(|\bSystem\.(?:out|err)\.print""")
        val BLOCKING = Regex("""\brunBlocking\b""")

        /** A letter that is not a to z. */
        private const val OTHER = """[\p{L}&&[^A-Za-z]]"""

        /**
         * `\b`, `\w` and `\W` know only a to z: next to `ш` or `ə` a `\b` never or always matches, and `\W` takes every
         * Cyrillic letter for punctuation. `(?<!\p{L})`, `(?!\p{L})` and `[^\p{L}]` say what is meant.
         */
        val ASCII_ONLY =
            Regex(
                listOf(
                    // A letter, a set or a group with a letter of another alphabet, right before or after a boundary, groups two deep.
                    """$OTHER[)]*[?*+]?\\{1,2}b""",
                    """\[[^\]"]*$OTHER[^\]"]*][)]*[?*+]?\\{1,2}b""",
                    """$OTHER[^()"]*\)?(?:[^()"]|\([^()"]*\))*\)[?*+]?\\{1,2}b""",
                    """\\{1,2}b[)]*(?:\((?:\?:)?)*(?:$OTHER|\[[^\]"]*$OTHER)""",
                    """\\{1,2}b\((?:[^()"]|\([^()"]*\))*\(?[^()"]*$OTHER""",
                    """\\{1,2}[wW][^"]*$OTHER""",
                    """$OTHER[^"]*\\{1,2}[wW]""",
                ).joinToString("|"),
            )

        /** A pattern between slashes, or a text that may be the source of one. */
        val SCRIPT_PATTERN =
            Regex("""(?<![\w)\]])/(?:\\.|\[(?:\\.|[^\]\\])*]|[^/\\\[])+/[a-z]*|'(?:\\.|[^'\\])*'|"(?:\\.|[^"\\])*"|`(?:\\.|[^`\\])*`""")
        val NOT_SOURCES = setOf("build", ".gradle", ".git", "node_modules")
        const val MOST_LINES = 800

        /** Written before the rule (docs/TECH_DEBT.md); a file that was put right leaves the list, no new one joins. */
        val OLD_PATTERNS = emptySet<String>()

        /**
         * Larger than [MOST_LINES] before the rule, with the most lines each may have: its size on 2026-12-30 and a little
         * room. A file that got smaller gets a lower number or leaves the list; no number is raised and none is added.
         */
        val LARGE_ALREADY =
            mapOf(
                "StepExecutor.kt" to 2080,
                "PlaywrightBrowserSession.kt" to 1780,
                "DefaultAgentLoop.kt" to 1580,
                "DefaultCampaignRunner.kt" to 1300,
                "ScenarioComposer.kt" to 1430,
                "DefaultCampaignValidator.kt" to 1250,
                "PanelRunsAdapter.kt" to 1060,
                "Browser.kt" to 1250,
                "CampaignYamlMapper.kt" to 970,
                "AppContainer.kt" to 910,
                "DefaultAssertionEvaluator.kt" to 930,
                "ExplorationJson.kt" to 900,
            )
    }
}
