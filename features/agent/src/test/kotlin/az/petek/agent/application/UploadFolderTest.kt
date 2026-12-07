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

package az.petek.agent.application

import az.petek.agent.domain.UploadFiles.Lookup
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The test files folder (`PETEK_UPLOADS_DIR`): a tester attaches a file of it by name, and nothing else. */
class UploadFolderTest {
    @TempDir
    lateinit var dir: Path

    private val folder by lazy {
        Files.createDirectories(dir.resolve("uploads/tickets"))
        Files.writeString(dir.resolve("uploads/report.pdf"), "%PDF")
        Files.writeString(dir.resolve("uploads/tickets/photo.png"), "png")
        Files.writeString(dir.resolve("secret.key"), "key")
        UploadFolder(dir.resolve("uploads"))
    }

    private fun refusal(name: String): String = folder.find(name).shouldBeInstanceOf<Lookup.Refused>().reason

    @Test
    fun `a file of the folder is found by its name, also in a subfolder`() {
        folder.find("report.pdf") shouldBe Lookup.Found(dir.resolve("uploads/report.pdf").toRealPath())
        folder.find(" tickets/photo.png ") shouldBe Lookup.Found(dir.resolve("uploads/tickets/photo.png").toRealPath())
    }

    @Test
    fun `a path of the machine, a way out of the folder and a missing file are refused, naming the files there are`() {
        refusal(dir.resolve("secret.key").toString()) shouldContain "is a path of the machine"
        refusal("../secret.key") shouldContain "leaves the test files folder"
        refusal("tickets/../../secret.key") shouldContain "leaves the test files folder"
        refusal("") shouldContain "empty"
        val missing = refusal("invoice.pdf")
        missing shouldContain "there is no test file 'invoice.pdf'"
        missing shouldContain "test files: report.pdf, tickets/photo.png"
        refusal("tickets") shouldContain "there is no test file"
    }

    @Test
    fun `a link inside the folder that points outside it is refused`() {
        val link = folder.let { dir.resolve("uploads/key.txt") }
        Files.createSymbolicLink(link, dir.resolve("secret.key"))

        refusal("key.txt") shouldContain "points outside the test files folder"
    }

    @Test
    fun `without the folder nothing can be attached`() {
        UploadFolder(dir.resolve("none")).find("report.pdf").shouldBeInstanceOf<Lookup.Refused>().reason shouldContain
            "the folder ${dir.resolve("none")} has no files"
    }
}
