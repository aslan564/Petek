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

package az.petek.evidence.infrastructure

import az.petek.core.ids.StepId
import az.petek.evidence.domain.ArtifactType
import az.petek.evidence.infrastructure.EvidenceFixtures.RUN
import az.petek.evidence.infrastructure.EvidenceFixtures.assertion
import az.petek.evidence.infrastructure.EvidenceFixtures.finding
import az.petek.evidence.infrastructure.EvidenceFixtures.run
import az.petek.evidence.infrastructure.EvidenceFixtures.step
import az.petek.evidence.infrastructure.EvidenceFixtures.withStore
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** A link's token (an e-mail confirmation, a reset link) must never reach the evidence a report is built from. */
class SensitiveEvidenceTest {
    @TempDir
    lateinit var dir: Path

    // A made-up token, joined at run time so secret scanners do not take the test for a leak.
    private val jwt = listOf("eyJ" + "hbGciOiJub25lIn0", "eyJ" + "zdWIiOiJ0ZXN0ZXIifQ", "ZmFrZS1zaWduYXR1cmU").joinToString(".")
    private val link = "https://portal.example/registration/verify?token=$jwt&lang=az"

    @Test
    fun `a step's action and detail are stored without the link's token`() =
        withStore(dir) { store, _ ->
            store.create(run())
            store.step(step("stp_1").copy(action = "navigate $link", detail = "OK: opened $link."))

            val stored = store.steps(RUN).single()

            stored.detail shouldBe "OK: opened https://portal.example/registration/verify?token=***&lang=az."
            stored.action shouldNotContain jwt
        }

    @Test
    fun `findings and assertions are stored without tokens`() =
        withStore(dir) { store, _ ->
            store.create(run())
            store.finding(finding("fnd_1").copy(a = "goto $link", b = "reset?code=884213", note = "saw $jwt"))
            store.assertion(assertion("visible_text").copy(observed = "url $link"))

            val finding = store.findings(RUN).single()
            finding.a shouldNotContain jwt
            finding.b shouldBe "reset?code=***"
            finding.note shouldBe "saw ***"
            store.assertions(RUN).single().observed shouldNotContain jwt
        }

    @Test
    fun `text artifacts are written without tokens, pictures are left alone`() =
        runTest {
            val store = FileSystemArtifactStore(dir)
            val yaml = store.write(RUN, StepId("stp_1"), "a01", ArtifactType.A11Y, "- link \"Confirm\": /url: $link".toByteArray())
            val png = byteArrayOf(1, 2, 3)
            val picture = store.write(RUN, StepId("stp_1"), "a01", ArtifactType.SCREENSHOT, png)

            Files.readString(store.resolve(yaml)) shouldNotContain jwt
            Files.readAllBytes(store.resolve(picture)).toList() shouldBe png.toList()
        }
}
