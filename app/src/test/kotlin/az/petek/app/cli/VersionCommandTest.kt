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

import az.petek.app.PetekVersion
import az.petek.app.testing.CliHarness
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class VersionCommandTest {
    @TempDir
    lateinit var dir: Path

    @Test
    fun `--version and version print the installed version, and how it was started when a launcher says so`() =
        runBlocking<Unit> {
            val plain = CliHarness(dir)
            plain.run("--version").let {
                it.statusCode shouldBe 0
                it.stdout.trim() shouldBe "petek ${PetekVersion.current}"
            }
            plain.run("version").stdout.trim() shouldBe "petek ${PetekVersion.current}"

            val launched = CliHarness(dir, environment = mapOf("PETEK_LAUNCHER" to "npm@0.7.0", "PETEK_BUNDLE_SHA256" to "ab".repeat(32)))
            launched.run("--version").stdout.trim() shouldBe
                "petek ${PetekVersion.current} (npm@0.7.0, bundle sha256 ${"ab".repeat(32)})"
        }
}
