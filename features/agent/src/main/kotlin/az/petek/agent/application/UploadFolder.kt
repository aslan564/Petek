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

import az.petek.agent.domain.UploadFiles
import az.petek.agent.domain.UploadFiles.Lookup
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

/**
 * The test files under [root] (`PETEK_UPLOADS_DIR`). A name is a path relative to [root] (`report.pdf`,
 * `tickets/photo.png`); an absolute path, a `..` that leaves the folder and a link that points outside it are refused,
 * as is anything that is not a readable file. A refusal names the files there are, so the AI can pick one.
 */
class UploadFolder(
    private val root: Path,
) : UploadFiles {
    override fun find(name: String): Lookup {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return refused("the file name is empty")
        val given =
            try {
                Path.of(trimmed)
            } catch (_: java.nio.file.InvalidPathException) {
                return refused("'$trimmed' is not a file name")
            }
        if (given.isAbsolute || trimmed.startsWith("/") || trimmed.startsWith("\\")) {
            return refused("'$trimmed' is a path of the machine; name a file of the test files folder")
        }
        val base = root.toAbsolutePath().normalize()
        val file = base.resolve(given).normalize()
        if (!file.startsWith(base)) return refused("'$trimmed' leaves the test files folder")
        if (!file.isRegularFile()) return refused("there is no test file '$trimmed'")
        return try {
            val real = file.toRealPath()
            if (!real.startsWith(base.toRealPath())) return refused("'$trimmed' points outside the test files folder")
            if (!Files.isReadable(real)) return refused("'$trimmed' cannot be read")
            Lookup.Found(real)
        } catch (e: IOException) {
            refused("'$trimmed' cannot be read: ${e.message}")
        }
    }

    private fun refused(problem: String): Lookup.Refused {
        val names = names()
        val offer = if (names.isEmpty()) "the folder $root has no files" else "test files: ${names.joinToString(", ")}"
        return Lookup.Refused("$problem ($offer)")
    }

    /** Up to [MAX_LISTED] file names, relative to [root], sorted. */
    private fun names(): List<String> {
        val base = root.toAbsolutePath().normalize()
        if (!Files.isDirectory(base)) return emptyList()
        return try {
            Files.walk(base, MAX_DEPTH).use { paths ->
                paths
                    .filter { it.isRegularFile() && !it.name.startsWith(".") }
                    .map { base.relativize(it).joinToString("/") }
                    .sorted()
                    .limit(MAX_LISTED.toLong())
                    .toList()
            }
        } catch (_: IOException) {
            emptyList()
        }
    }

    private companion object {
        const val MAX_LISTED = 30
        const val MAX_DEPTH = 4
    }
}
