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

package az.petek.app.cli

import az.petek.app.testing.AgentAnswers
import az.petek.app.testing.AgentPrompt
import az.petek.app.testing.CliHarness
import az.petek.app.testing.CliHarness.Companion.tinyCampaign
import az.petek.app.testing.scriptedLlm
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.w3c.dom.Element
import java.nio.file.Files
import java.nio.file.Path
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The shapes of the files other programs read: `petek --json findings` and `petek --json compare` (a coding AI, CI),
 * the JUnit XML and the SARIF file (CI systems and code scanning). A shape is every key, element and attribute with the kind of its value, not
 * the value: a reworded message passes, a renamed, moved or dropped field fails, so a format never changes without
 * notice again (the testers' 0.6.0 report, P6).
 *
 * The expected shapes are in `src/test/resources/golden/`. A change on purpose: run the test once with
 * `PETEK_UPDATE_GOLDEN=true`, which rewrites them, and say in the release notes what changed for the readers.
 */
class PublishedFormatsTest {
    @TempDir
    lateinit var dir: Path

    private val llm =
        scriptedLlm { request ->
            if ("Look at the home page" in AgentPrompt.of(request).task) {
                AgentAnswers.problem("element_missing", "the home page has no menu")
            } else {
                AgentAnswers.done("company created")
            }
        }

    @Test
    fun `findings json, JUnit XML and SARIF keep their published shapes`() =
        runBlocking<Unit> {
            val cli = CliHarness(dir, llm = llm)
            cli.write("tiny.yaml", tinyCampaign())
            val run = cli.run("run", "tiny.yaml", "--ci")
            val junit = Path.of(Regex("JUnit XML: (\\S+)").find(run.stdout)!!.groupValues[1])
            val sarif = Path.of(Regex("SARIF: (\\S+)").find(run.stdout)!!.groupValues[1])
            val findings = cli.run("--json", "findings", "latest").stdout

            val shapes =
                mapOf(
                    "findings.shape.json" to jsonShape(findings),
                    "junit.shape.txt" to xmlShape(Files.readString(junit)),
                    "sarif.shape.json" to jsonShape(Files.readString(sarif)),
                )

            shapes.shouldMatchGolden()
        }

    /** Built from a comparison with every part filled in: a CLI run of the fake browser takes no page looks. */
    @Test
    fun `compare json keeps its published shape`() {
        val document = CompareOutput.document(ComparisonTestData.result(dir.resolve("report")), dir)

        mapOf("compare.shape.json" to jsonShape(document.toString())).shouldMatchGolden()
    }

    /** Each shape against its golden file, or, with `PETEK_UPDATE_GOLDEN=true`, written as the new golden file. */
    private fun Map<String, String>.shouldMatchGolden() {
        if (System.getenv("PETEK_UPDATE_GOLDEN") == "true") {
            forEach { (name, shape) -> Files.writeString(goldenSource(name), shape) }
            return
        }
        mapValues { (name, _) -> golden(name) } shouldBe this
    }

    private fun golden(name: String): String? = javaClass.getResource("/golden/$name")?.readText()

    /** The golden file in the sources (not the copy on the test classpath), found from the working directory up. */
    private fun goldenSource(name: String): Path {
        var at: Path? = Path.of("").toAbsolutePath()
        while (at != null) {
            listOf("src/test/resources/golden", "app/src/test/resources/golden")
                .map(at::resolve)
                .firstOrNull { Files.isDirectory(it.parent) }
                ?.let { return Files.createDirectories(it).resolve(name) }
            at = at.parent
        }
        error("app/src/test/resources not found above ${Path.of("").toAbsolutePath()}")
    }

    private companion object {
        private val PRETTY = Json { prettyPrint = true }

        fun jsonShape(text: String): String = PRETTY.encodeToString(JsonElement.serializer(), shapeOf(Json.parseToJsonElement(text))) + "\n"

        /** Objects keep their keys (sorted), arrays become the merged shape of their items, values become their kind. */
        fun shapeOf(element: JsonElement): JsonElement =
            when (element) {
                is JsonObject -> {
                    JsonObject(element.toSortedMap().mapValues { shapeOf(it.value) })
                }

                is JsonArray -> {
                    JsonArray(
                        element
                            .map(::shapeOf)
                            .reduceOrNull(::merge)
                            ?.let(::listOf)
                            .orEmpty(),
                    )
                }

                JsonNull -> {
                    JsonPrimitive("null")
                }

                is JsonPrimitive -> {
                    JsonPrimitive(kindOf(element))
                }
            }

        fun kindOf(value: JsonPrimitive): String =
            when {
                value.isString -> "string"
                value.booleanOrNull != null -> "boolean"
                value.doubleOrNull != null -> "number"
                else -> "unknown"
            }

        /**
         * Two shapes of items of one array: objects join their keys; a value that is null or missing in one item is optional
         * (`string?`).
         */
        fun merge(
            a: JsonElement,
            b: JsonElement,
        ): JsonElement =
            when {
                a is JsonObject && b is JsonObject -> {
                    JsonObject(
                        (a.keys + b.keys).sorted().associateWith { key ->
                            val both = listOfNotNull(a[key], b[key]).reduce(::merge)
                            if (key in a && key in b) both else merge(both, JsonPrimitive("null"))
                        },
                    )
                }

                a is JsonArray && b is JsonArray -> {
                    JsonArray((a + b).reduceOrNull(::merge)?.let(::listOf).orEmpty())
                }

                a is JsonPrimitive && b is JsonPrimitive -> {
                    val kinds = (a.content.split("|") + b.content.split("|")).map { it.removeSuffix("?") }.toSet()
                    val optional = "null" in kinds || a.content.endsWith("?") || b.content.endsWith("?")
                    val present = (kinds - "null").sorted().joinToString("|")
                    JsonPrimitive(
                        when {
                            present.isEmpty() -> "null"
                            optional -> "$present?"
                            else -> present
                        },
                    )
                }

                // An object or a list that is missing or null in some items: its shape stands.
                a == JsonPrimitive("null") -> {
                    b
                }

                b == JsonPrimitive("null") -> {
                    a
                }

                else -> {
                    JsonPrimitive("mixed")
                }
            }

        /** One line per distinct element path with its attribute names, in document order. */
        fun xmlShape(text: String): String {
            val root =
                DocumentBuilderFactory
                    .newInstance()
                    .newDocumentBuilder()
                    .parse(text.byteInputStream())
                    .documentElement
            val lines = LinkedHashSet<String>()

            fun visit(
                element: Element,
                parent: String,
            ) {
                val path = "$parent/${element.tagName}"
                val attributes = (0 until element.attributes.length).map { element.attributes.item(it).nodeName }.sorted()
                lines += if (attributes.isEmpty()) path else "$path ${attributes.joinToString(" ") { "@$it" }}"
                val children = element.childNodes
                (0 until children.length).map(children::item).filterIsInstance<Element>().forEach { visit(it, path) }
            }
            visit(root, "")
            return lines.joinToString("\n", postfix = "\n")
        }
    }
}
