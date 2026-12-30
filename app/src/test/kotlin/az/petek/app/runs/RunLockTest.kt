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

package az.petek.app.runs

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.TimeUnit

/** One run at a time over one evidence store (the owner's decision of 2026-09-30). */
class RunLockTest {
    @TempDir
    lateinit var dir: Path

    private fun lock() = RunLock(dir.resolve("evidence").resolve(RunLock.FILE_NAME)) { Instant.parse("2026-09-30T10:00:00Z") }

    @Test
    fun `a second run is refused while the first holds the lock, naming who holds it, and may start once it is let go`() {
        val first = lock().acquire("petek run")

        val refused = shouldThrow<RunLockBusyException> { lock().acquire("the panel") }

        refused.holder shouldContain "petek run"
        refused.message shouldContain "PETEK_EVIDENCE_DIR"
        refused.message shouldContain "PETEK_DB"
        refused.holder shouldContain "pid ${ProcessHandle.current().pid()}"
        refused.holder shouldContain "since 2026-09-30T10:00:00Z"
        first.close()
        lock().acquire("the panel").close()
        Files.readString(dir.resolve("evidence").resolve(RunLock.FILE_NAME)) shouldBe ""
    }

    @Test
    fun `a second run refused in this process leaves the first run's lock in place for every other process`() {
        val file = dir.resolve("evidence").resolve(RunLock.FILE_NAME)
        val first = lock().acquire("the panel")

        shouldThrow<RunLockBusyException> { lock().acquire("petek test") }.holder shouldContain "the panel"

        // Another process must still find the store taken.
        otherProcessTries(file) shouldBe "busy"
        first.close()
        otherProcessTries(file) shouldBe "locked"
    }

    @Test
    fun `the other process's answer is read from its output alone, whatever the JVM prints on stderr`() {
        val file = dir.resolve("evidence").resolve(RunLock.FILE_NAME)
        val first = lock().acquire("the panel")

        // A JVM started with JAVA_TOOL_OPTIONS (proxies, CI images) writes "Picked up JAVA_TOOL_OPTIONS: ..." to stderr.
        otherProcessTries(file, mapOf("JAVA_TOOL_OPTIONS" to "-Dpetek.probe=1")) shouldBe "busy"
        first.close()
    }

    /**
     * Runs a separate JVM that tries the lock on [file] once and says `locked` or `busy` on stdout; [env] is added to its
     * environment. Its stderr is dropped: the JVM writes notes there that are not the probe's answer.
     */
    private fun otherProcessTries(
        file: Path,
        env: Map<String, String> = emptyMap(),
    ): String {
        val probe =
            dir.resolve("LockProbe.java").also {
                if (!Files.exists(it)) {
                    Files.writeString(
                        it,
                        """
                        import java.nio.channels.FileChannel;
                        import java.nio.file.Path;
                        import java.nio.file.StandardOpenOption;
                        public class LockProbe {
                            public static void main(String[] args) throws Exception {
                                try (var channel = FileChannel.open(Path.of(args[0]), StandardOpenOption.WRITE)) {
                                    var lock = channel.tryLock();
                                    System.out.print(lock == null ? "busy" : "locked");
                                }
                            }
                        }
                        """.trimIndent(),
                    )
                }
            }
        val java =
            ProcessHandle
                .current()
                .info()
                .command()
                .orElseThrow()
        val process =
            ProcessBuilder(java, probe.toString(), file.toString())
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .also { it.environment().putAll(env) }
                .start()
        check(process.waitFor(60, TimeUnit.SECONDS)) { "the lock probe did not finish" }
        return process.inputStream
            .bufferedReader()
            .readText()
            .trim()
    }
}
