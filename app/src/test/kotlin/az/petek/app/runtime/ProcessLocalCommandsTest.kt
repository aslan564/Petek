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

package az.petek.app.runtime

import az.petek.campaign.domain.LocalCommand
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class ProcessLocalCommandsTest {
    @TempDir
    lateinit var dir: Path

    @Test
    fun `a program runs in the campaign directory and its output is kept`() =
        runTest {
            Files.writeString(dir.resolve("hi.txt"), "hello")
            val result = ProcessLocalCommands().run(LocalCommand(listOf("cat", "hi.txt")), dir)
            result.exitCode shouldBe 0
            result.output.trim() shouldBe "hello"
        }

    @Test
    fun `a non-zero exit is returned with the output`() =
        runTest {
            val result = ProcessLocalCommands().run(LocalCommand(listOf("sh", "-c", "echo no && exit 3")), dir)
            result.exitCode shouldBe 3
            result.output shouldContain "no"
        }
}
