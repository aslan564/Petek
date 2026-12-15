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
import java.io.UncheckedIOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.stream.Stream
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

/**
 * The test files under [root] (`PETEK_UPLOADS_DIR`). A name is a path relative to [root] (`report.pdf`,
 * `tickets/photo.png`); an absolute path, a `..` that leaves the folder, a link that points outside it and a hidden file
 * (a name or folder starting with `.`, also behind a link) are refused, as is anything that is not a readable file.
 * A refusal names the files there are, so the AI can pick one.
 */
class UploadFolder internal constructor(
    private val root: Path,
    private val walk: (Path, Int) -> Stream<Path>,
) : UploadFiles {
    constructor(root: Path) : this(root, { start, depth -> Files.walk(start, depth) })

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
        if (isHidden(base.relativize(file))) return refused(hidden(trimmed))
        if (!file.isRegularFile()) return refused("there is no test file '$trimmed'")
        return try {
            val real = file.toRealPath()
            val realBase = base.toRealPath()
            if (!real.startsWith(realBase)) return refused("'$trimmed' points outside the test files folder")
            if (isHidden(realBase.relativize(real))) return refused(hidden(trimmed))
            if (!Files.isReadable(real)) return refused("'$trimmed' cannot be read")
            Lookup.Found(real)
        } catch (e: IOException) {
            refused("'$trimmed' cannot be read: ${e.message}")
        }
    }

    /** A dot-file or anything in a dot-folder (`.env`, `.git/config`) is configuration or a secret, never a test file. */
    private fun isHidden(relative: Path): Boolean = relative.any { it.name.startsWith(".") }

    /** Whether the file a listed path leads to (through links) is one [find] would attach. */
    private fun isOffered(path: Path): Boolean =
        try {
            val realBase = root.toAbsolutePath().normalize().toRealPath()
            val real = path.toRealPath()
            real.startsWith(realBase) && !isHidden(realBase.relativize(real))
        } catch (_: IOException) {
            false
        }

    private fun hidden(name: String) = "'$name' is hidden; files whose name or folder starts with '.' are never attached"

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
            walk(base, MAX_DEPTH).use { paths ->
                paths
                    .filter { it.isRegularFile() && !isHidden(base.relativize(it)) && isOffered(it) }
                    .map { base.relativize(it).joinToString("/") }
                    .sorted()
                    .limit(MAX_LISTED.toLong())
                    .toList()
            }
        } catch (_: IOException) {
            emptyList()
        } catch (_: UncheckedIOException) {
            // The walk reads lazily: a folder that cannot be listed half-way through fails while the stream runs.
            emptyList()
        }
    }

    private companion object {
        const val MAX_LISTED = 30
        const val MAX_DEPTH = 4
    }
}
