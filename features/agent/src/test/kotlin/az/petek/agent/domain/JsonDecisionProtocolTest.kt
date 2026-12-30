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

package az.petek.agent.domain

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import kotlin.time.Duration.Companion.seconds

class JsonDecisionProtocolTest {
    private val protocol = JsonDecisionProtocol()

    private fun parse(json: String): DecisionParse = protocol.parse(Json.parseToJsonElement(json).jsonObject)

    private fun action(json: String): AgentAction = parse(json).shouldBeInstanceOf<DecisionParse.Valid>().decision.action

    private fun error(json: String): String = parse(json).shouldBeInstanceOf<DecisionParse.Invalid>().error

    @ParameterizedTest(name = "{0}")
    @MethodSource("validDecisions")
    fun `every tool parses into its whitelisted action`(
        json: String,
        expected: AgentAction,
    ) {
        val decision = parse(json).shouldBeInstanceOf<DecisionParse.Valid>().decision
        decision.action shouldBe expected
        decision.reason shouldBe "because"
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidDecisions")
    fun `missing or wrong arguments are rejected with a precise message`(
        json: String,
        expectedMessagePart: String,
    ) {
        error(json) shouldContain expectedMessagePart
    }

    @Test
    fun `tool names in the schema, the parser and the actions agree`() {
        protocol.toolNames shouldContainExactly
            listOf(
                "navigate",
                "click",
                "press",
                "type",
                "select",
                "fill_form",
                "upload_file",
                "find_element",
                "read_page",
                "read_text",
                "wait_text",
                "pause",
                "get_email_code",
                "get_phone_code",
                "done",
                "report_problem",
            )
        validDecisions().map { it.get()[1] as AgentAction }.map { it.toolName }.toSet() shouldBe protocol.toolNames.toSet()
    }

    @Test
    fun `an unknown tool lists the allowed tools`() {
        val message = error("""{"reason": "r", "tool": "execute_js", "text": "alert(1)"}""")
        message shouldContain "Unknown tool 'execute_js'"
        protocol.toolNames.forEach { message shouldContain it }
    }

    @Test
    fun `a missing tool or reason is invalid`() {
        error("""{"reason": "r"}""") shouldContain "Missing required field 'tool'"
        error("""{"tool": "click", "ref": 1}""") shouldContain "Missing required field 'reason'"
        error("""{"reason": "   ", "tool": "click", "ref": 1}""") shouldContain "Missing required field 'reason'"
    }

    @Test
    fun `tool names are matched case-insensitively and trimmed`() {
        action("""{"reason": "because", "tool": " CLICK ", "ref": 3}""") shouldBe AgentAction.Click(3)
    }

    @Test
    fun `a pause defaults to 5 seconds and is clamped to 1-60`() {
        (action("""{"reason": "r", "tool": "pause"}""") as AgentAction.Pause).duration shouldBe 5.seconds
        (action("""{"reason": "r", "tool": "pause", "seconds": 0}""") as AgentAction.Pause).duration shouldBe 1.seconds
        (action("""{"reason": "r", "tool": "pause", "seconds": 600}""") as AgentAction.Pause).duration shouldBe 60.seconds
    }

    @Test
    fun `wait timeout defaults to 10 seconds and is clamped to 1-60`() {
        (action("""{"reason": "r", "tool": "wait_text", "text": "Hazır"}""") as AgentAction.WaitText).timeout shouldBe 10.seconds
        (action("""{"reason": "r", "tool": "wait_text", "text": "Hazır", "timeout_s": 0}""") as AgentAction.WaitText).timeout shouldBe
            1.seconds
        (action("""{"reason": "r", "tool": "wait_text", "text": "Hazır", "timeout_s": -5}""") as AgentAction.WaitText).timeout shouldBe
            1.seconds
        (action("""{"reason": "r", "tool": "wait_text", "text": "Hazır", "timeout_s": 600}""") as AgentAction.WaitText).timeout shouldBe
            60.seconds
        (action("""{"reason": "r", "tool": "wait_text", "text": "Hazır", "timeout_s": 25}""") as AgentAction.WaitText).timeout shouldBe
            25.seconds
    }

    @Test
    fun `JSON null means absent and numeric strings are accepted`() {
        action("""{"reason": "r", "tool": "click", "ref": "7", "text": null, "url": null}""") shouldBe AgentAction.Click(7)
        action("""{"reason": "r", "tool": "click", "ref": 7.0}""") shouldBe AgentAction.Click(7)
        action("""{"reason": "r", "tool": "type", "ref": 2, "text": "x", "submit": "true"}""") shouldBe AgentAction.Type(2, "x", true)
        action("""{"reason": "r", "tool": "done", "summary": "ok", "success": null}""") shouldBe AgentAction.Done("ok", true, null)
    }

    @Test
    fun `typed text is kept verbatim, including spaces and empty text that clears a field`() {
        action("""{"reason": "r", "tool": "type", "ref": 2, "text": "  {self.password} "}""") shouldBe
            AgentAction.Type(2, "  {self.password} ", false)
        action("""{"reason": "r", "tool": "type", "ref": 2, "text": ""}""") shouldBe AgentAction.Type(2, "", false)
    }

    @Test
    fun `done keeps a trimmed object id and drops a blank one`() {
        action("""{"reason": "r", "tool": "done", "summary": "Elan yaradıldı", "object_id": " a42 "}""") shouldBe
            AgentAction.Done("Elan yaradıldı", true, "a42")
        action("""{"reason": "r", "tool": "done", "summary": "x", "object_id": "  ", "success": false}""") shouldBe
            AgentAction.Done("x", false, null)
    }

    @Test
    fun `problem kinds are normalised and unknown kinds become other`() {
        (action("""{"reason": "r", "tool": "report_problem", "kind": "PERMISSION-DENIED", "note": "403"}""") as AgentAction.ReportProblem)
            .kind shouldBe ProblemKind.PERMISSION_DENIED
        (action("""{"reason": "r", "tool": "report_problem", "kind": "unexpected ui", "note": "n"}""") as AgentAction.ReportProblem)
            .kind shouldBe ProblemKind.UNEXPECTED_UI
        (action("""{"reason": "r", "tool": "report_problem", "kind": "weird", "note": "n"}""") as AgentAction.ReportProblem)
            .kind shouldBe ProblemKind.OTHER
        (action("""{"reason": "r", "tool": "report_problem", "note": "n"}""") as AgentAction.ReportProblem).kind shouldBe ProblemKind.OTHER
    }

    @Test
    fun `navigation accepts site paths and http(s) URLs only`() {
        action("""{"reason": "r", "tool": "navigate", "url": "/tickets?status=open"}""") shouldBe
            AgentAction.Navigate("/tickets?status=open")
        action("""{"reason": "r", "tool": "navigate", "url": "https://staging.portal.example/x"}""") shouldBe
            AgentAction.Navigate("https://staging.portal.example/x")
        action("""{"reason": "r", "tool": "navigate", "url": "HTTP://host/"}""") shouldBe AgentAction.Navigate("HTTP://host/")
        listOf("//evil.example/x", "tickets", "javascript:alert(1)", "file:///etc/passwd", "ftp://host/x", "https:///nohost", "/a b")
            .forEach { url -> error("""{"reason": "r", "tool": "navigate", "url": "$url"}""") shouldContain "'url' must be a path" }
    }

    @Test
    fun `the schema is strict-compatible and lists every tool and problem kind`() {
        val schema = protocol.responseSchema()
        schema["type"]?.jsonPrimitive?.content shouldBe "object"
        schema["additionalProperties"] shouldBe JsonPrimitive(false)
        schema["required"]!!.jsonArray.map { it.jsonPrimitive.content } shouldContainExactly listOf("reason", "tool")
        val properties = schema["properties"]!!.jsonObject
        properties.keys shouldContainExactlyInAnyOrder
            listOf(
                "reason",
                "tool",
                "ref",
                "key",
                "text",
                "url",
                "selector",
                "option",
                "file",
                "submit",
                "exact",
                "timeout_s",
                "seconds",
                "summary",
                "success",
                "object_id",
                "kind",
                "note",
                "fields",
                "submit_ref",
            )
        properties.enumOf("tool") shouldContainExactly protocol.toolNames
        properties.enumOf("kind") shouldContainExactly ProblemKind.entries.map { it.key }
        properties.typeOf("ref") shouldBe "integer"
        properties.typeOf("timeout_s") shouldBe "integer"
        properties.typeOf("submit") shouldBe "boolean"
        properties.typeOf("success") shouldBe "boolean"
        properties.typeOf("summary") shouldBe "string"
        properties.typeOf("submit_ref") shouldBe "integer"
        properties.typeOf("fields") shouldBe "array"
        val field = properties["fields"]!!.jsonObject["items"]!!.jsonObject
        field["additionalProperties"] shouldBe JsonPrimitive(false)
        field["required"]!!.jsonArray.map { it.jsonPrimitive.content } shouldContainExactly listOf("ref", "text")
        field["properties"]!!.jsonObject.typeOf("ref") shouldBe "integer"
        field["properties"]!!.jsonObject.typeOf("text") shouldBe "string"
        schema.toString().let { text ->
            listOf("minimum", "maximum", "minLength", "maxLength", "oneOf", "pattern").forEach { keyword ->
                text.contains("\"$keyword\"") shouldBe false
            }
        }
    }

    @Test
    fun `the tool reference describes every tool and the placeholders`() {
        val reference = protocol.describeTools()
        protocol.toolNames.forEach { reference shouldContain "- $it(" }
        reference shouldContain "{vars.email_code}"
        reference shouldContain "{vars.phone_code}"
        reference shouldContain "permission_denied"
    }

    @Test
    fun `fill_form keeps the fields in order, verbatim, with an optional submit element`() {
        action(
            """{"reason": "r", "tool": "fill_form", "fields": [{"ref": "3", "text": " {self.name} "}, {"ref": 4, "text": ""}],
               "submit_ref": "9"}""",
        ) shouldBe AgentAction.FillForm(listOf(FormField(3, " {self.name} "), FormField(4, "")), submitRef = 9)
        action("""{"reason": "r", "tool": "fill_form", "fields": [{"ref": 3, "text": "x"}], "submit_ref": null}""") shouldBe
            AgentAction.FillForm(listOf(FormField(3, "x")), submitRef = null)
    }

    @Test
    fun `fill_form takes at most the field limit`() {
        val fields = (1..AgentAction.FillForm.MAX_FIELDS).joinToString { """{"ref": $it, "text": "x"}""" }
        (action("""{"reason": "r", "tool": "fill_form", "fields": [$fields]}""") as AgentAction.FillForm).fields.size shouldBe
            AgentAction.FillForm.MAX_FIELDS
        val tooMany = (1..AgentAction.FillForm.MAX_FIELDS + 1).joinToString { """{"ref": $it, "text": "x"}""" }
        error("""{"reason": "r", "tool": "fill_form", "fields": [$tooMany]}""") shouldContain
            "'fields' must hold 1 to ${AgentAction.FillForm.MAX_FIELDS} fields"
    }

    @Test
    fun `the tool reference tells the model to fill a form in one decision`() {
        protocol.describeTools() shouldContain "- fill_form(fields, submit_ref?)"
    }

    private fun JsonObject.enumOf(name: String) = this[name]!!.jsonObject["enum"]!!.jsonArray.map { it.jsonPrimitive.content }

    private fun JsonObject.typeOf(name: String) = this[name]!!.jsonObject["type"]!!.jsonPrimitive.content

    companion object {
        @JvmStatic
        fun validDecisions(): List<Arguments> =
            listOf(
                Arguments.of(
                    """{"reason": "because", "tool": "navigate", "url": "/announcements"}""",
                    AgentAction.Navigate("/announcements"),
                ),
                Arguments.of("""{"reason": "because", "tool": "click", "ref": 12}""", AgentAction.Click(12)),
                Arguments.of("""{"reason": "because", "tool": "press", "ref": 12, "key": "Enter"}""", AgentAction.Press(12, "Enter")),
                Arguments.of(
                    """{"reason": "because", "tool": "type", "ref": 5, "text": "{self.password}", "submit": true}""",
                    AgentAction.Type(5, "{self.password}", true),
                ),
                Arguments.of("""{"reason": "because", "tool": "type", "ref": 5, "text": "Salam"}""", AgentAction.Type(5, "Salam", false)),
                Arguments.of("""{"reason": "because", "tool": "select", "ref": 4, "option": "IT"}""", AgentAction.Select(4, "IT")),
                Arguments.of(
                    """{"reason": "because", "tool": "fill_form", "fields": [{"ref": 1, "text": "{self.email}"},""" +
                        """ {"ref": 4, "text": "IT"}], "submit_ref": 3}""",
                    AgentAction.FillForm(listOf(FormField(1, "{self.email}"), FormField(4, "IT")), submitRef = 3),
                ),
                Arguments.of("""{"reason": "because", "tool": "read_page"}""", AgentAction.ReadPage),
                Arguments.of("""{"reason": "because", "tool": "find_element", "text": "Confirm"}""", AgentAction.FindElement("Confirm")),
                Arguments.of(
                    """{"reason": "because", "tool": "read_text", "selector": "[data-testid=\"ticket-status\"]"}""",
                    AgentAction.ReadText("[data-testid=\"ticket-status\"]"),
                ),
                Arguments.of(
                    """{"reason": "because", "tool": "wait_text", "text": "Sabah 10:00", "timeout_s": 20}""",
                    AgentAction.WaitText("Sabah 10:00", 20.seconds),
                ),
                Arguments.of(
                    """{"reason": "because", "tool": "wait_text", "text": "Ad", "exact": true}""",
                    AgentAction.WaitText("Ad", 10.seconds, exact = true),
                ),
                Arguments.of("""{"reason": "because", "tool": "pause", "seconds": 20}""", AgentAction.Pause(20.seconds)),
                Arguments.of(
                    """{"reason": "because", "tool": "upload_file", "ref": 4, "file": "report.pdf"}""",
                    AgentAction.UploadFile(4, "report.pdf"),
                ),
                Arguments.of("""{"reason": "because", "tool": "get_email_code"}""", AgentAction.GetEmailCode),
                Arguments.of("""{"reason": "because", "tool": "get_phone_code"}""", AgentAction.GetPhoneCode),
                Arguments.of("""{"reason": "because", "tool": " GET_PHONE_CODE ", "ref": null}""", AgentAction.GetPhoneCode),
                Arguments.of(
                    """{"reason": "because", "tool": "done", "summary": "Elan yaradıldı", "success": true, "object_id": "a1"}""",
                    AgentAction.Done("Elan yaradıldı", true, "a1"),
                ),
                Arguments.of(
                    """{"reason": "because", "tool": "report_problem", "kind": "permission_denied", "note": "403"}""",
                    AgentAction.ReportProblem(ProblemKind.PERMISSION_DENIED, "403"),
                ),
            )

        @JvmStatic
        fun invalidDecisions(): List<Arguments> =
            listOf(
                Arguments.of("""{"reason": "r", "tool": "navigate"}""", "Tool 'navigate' needs 'url'"),
                Arguments.of("""{"reason": "r", "tool": "navigate", "url": "  "}""", "Tool 'navigate' needs 'url'"),
                Arguments.of("""{"reason": "r", "tool": "click"}""", "Tool 'click' needs 'ref'"),
                Arguments.of("""{"reason": "r", "tool": "press", "ref": 2}""", "Tool 'press' needs 'key'"),
                Arguments.of("""{"reason": "r", "tool": "click", "ref": 0}""", "'ref' must be an element number ≥ 1"),
                Arguments.of("""{"reason": "r", "tool": "click", "ref": -3}""", "'ref' must be an element number ≥ 1"),
                Arguments.of("""{"reason": "r", "tool": "click", "ref": "abc"}""", "'ref' must be an integer, was \"abc\""),
                Arguments.of("""{"reason": "r", "tool": "click", "ref": 2.5}""", "'ref' must be an integer, was 2.5"),
                Arguments.of("""{"reason": "r", "tool": "click", "ref": [1]}""", "'ref' must be a single value"),
                Arguments.of("""{"reason": "r", "tool": "type", "text": "x"}""", "Tool 'type' needs 'ref'"),
                Arguments.of("""{"reason": "r", "tool": "type", "ref": 1}""", "Tool 'type' needs 'text'"),
                Arguments.of(
                    """{"reason": "r", "tool": "type", "ref": 1, "text": "x", "submit": "yes"}""",
                    "'submit' must be true or false",
                ),
                Arguments.of("""{"reason": "r", "tool": "select", "ref": 1}""", "Tool 'select' needs 'option'"),
                Arguments.of("""{"reason": "r", "tool": "select", "option": "IT"}""", "Tool 'select' needs 'ref'"),
                Arguments.of("""{"reason": "r", "tool": "fill_form"}""", "Tool 'fill_form' needs 'fields'"),
                Arguments.of("""{"reason": "r", "tool": "fill_form", "fields": []}""", "'fields' must hold 1 to 10 fields"),
                Arguments.of("""{"reason": "r", "tool": "fill_form", "fields": "a"}""", "'fields' must be a list"),
                Arguments.of("""{"reason": "r", "tool": "fill_form", "fields": [3]}""", "fields[1] must be an object"),
                Arguments.of("""{"reason": "r", "tool": "fill_form", "fields": [{"text": "x"}]}""", "fields[1] needs 'ref'"),
                Arguments.of("""{"reason": "r", "tool": "fill_form", "fields": [{"ref": 2}]}""", "fields[1] needs 'text'"),
                Arguments.of(
                    """{"reason": "r", "tool": "fill_form", "fields": [{"ref": 1, "text": "x"}, {"ref": 0, "text": "y"}]}""",
                    "fields[2]: 'ref' must be an element number ≥ 1",
                ),
                Arguments.of(
                    """{"reason": "r", "tool": "fill_form", "fields": [{"ref": 1, "text": "x"}, {"ref": 1, "text": "y"}]}""",
                    "Element [1] appears twice in 'fields'",
                ),
                Arguments.of(
                    """{"reason": "r", "tool": "fill_form", "fields": [{"ref": 1, "text": "x"}], "submit_ref": 1}""",
                    "'submit_ref' [1] is also one of the fields",
                ),
                Arguments.of(
                    """{"reason": "r", "tool": "fill_form", "fields": [{"ref": 1, "text": "x"}], "submit_ref": 0}""",
                    "'submit_ref' must be an element number ≥ 1",
                ),
                Arguments.of("""{"reason": "r", "tool": "read_text"}""", "Tool 'read_text' needs 'selector'"),
                Arguments.of("""{"reason": "r", "tool": "wait_text"}""", "Tool 'wait_text' needs 'text'"),
                Arguments.of("""{"reason": "r", "tool": "wait_text", "text": " "}""", "Tool 'wait_text' needs 'text'"),
                Arguments.of(
                    """{"reason": "r", "tool": "wait_text", "text": "x", "timeout_s": "soon"}""",
                    "'timeout_s' must be an integer",
                ),
                Arguments.of("""{"reason": "r", "tool": "done"}""", "Tool 'done' needs 'summary'"),
                Arguments.of("""{"reason": "r", "tool": "done", "summary": "ok", "success": 1}""", "'success' must be true or false"),
                Arguments.of("""{"reason": "r", "tool": "report_problem", "kind": "bug"}""", "Tool 'report_problem' needs 'note'"),
                Arguments.of(
                    """{"reason": "r", "tool": "report_problem", "kind": {"x": 1}, "note": "n"}""",
                    "'kind' must be a single value",
                ),
            )
    }

    @Test
    fun `only a tester that looks for mistakes may hand in a suspicion, and only one code can look up`() {
        val looking = JsonDecisionProtocol(suspects = true)

        fun said(text: String) = looking.parse(Json.parseToJsonElement(text).jsonObject)

        fun refused(text: String) = (said(text) as DecisionParse.Invalid).error
        val claim =
            """{"reason":"r","tool":"suspect","relation":"rows_obey","column":"Cost","compare":"at_least","value":"100","note":"n"}"""

        ("suspect" in protocol.toolNames) shouldBe false
        protocol.describeTools().contains("suspect") shouldBe false
        error(claim) shouldContain "Unknown tool 'suspect'"
        said(claim) shouldBe
            DecisionParse.Valid(
                AgentDecision(
                    "r",
                    AgentAction.Suspect(
                        Claim(Relation.ROWS_OBEY, "n", column = "Cost", comparison = Comparison.AT_LEAST, value = "100"),
                    ),
                ),
            )
        refused("""{"reason":"r","tool":"suspect","relation":"ugly","note":"n"}""") shouldContain "'relation' must be one of back,"
        refused("""{"reason":"r","tool":"suspect","relation":"back","note":"n"}""") shouldContain "needs 'text'"
        refused("""{"reason":"r","tool":"suspect","relation":"rows_obey","column":"Cost","note":"n"}""") shouldContain "needs 'compare'"
        Relation.entries.forEach { looking.describeTools() shouldContain "- ${it.key}(" }
    }
}
