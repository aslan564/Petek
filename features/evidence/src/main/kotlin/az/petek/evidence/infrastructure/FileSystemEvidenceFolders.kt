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

import az.petek.core.ids.RunId
import az.petek.evidence.domain.EvidenceFolders
import az.petek.evidence.domain.RunFootprint
import az.petek.evidence.domain.RunRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/**
 * The run folders under [root] (`<root>/<runId>/`, see [FileSystemArtifactStore]). A folder is a run's when its name is
 * a run id the store could have written; symbolic links (the scenario-named aliases) are never followed or counted.
 * A kept run carries a [KEEP_MARKER] file. Sizes are summed file by file; blocking I/O runs on [Dispatchers.IO].
 */
class FileSystemEvidenceFolders(
    root: Path,
    private val runs: RunRepository,
) : EvidenceFolders {
    private val root: Path = root.toAbsolutePath().normalize()

    override suspend fun footprints(): List<RunFootprint> {
        val folders = withContext(Dispatchers.IO) { runFolders() }
        return folders
            .map { folder ->
                val id = RunId(folder.name)
                val record = runs.find(id)
                val bytes = withContext(Dispatchers.IO) { sizeOf(folder) }
                RunFootprint(
                    runId = id,
                    startedAt = record?.startedAt ?: withContext(Dispatchers.IO) { Files.getLastModifiedTime(folder).toInstant() },
                    result = record?.result,
                    campaignName = record?.campaignName,
                    bytes = bytes,
                    kept = Files.exists(folder.resolve(KEEP_MARKER)),
                )
            }.sortedByDescending { it.startedAt }
    }

    override fun totalBytes(): Long = if (Files.isDirectory(root)) sizeOf(root) else 0

    override fun freeBytes(): Long {
        var existing: Path? = root
        while (existing != null && !Files.exists(existing)) existing = existing.parent
        return existing?.let { Files.getFileStore(it).usableSpace } ?: 0
    }

    override fun delete(runId: RunId) {
        val folder = root.resolve(ArtifactPaths.requireSafeRunId(runId))
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) return
        aliasesOf(folder).forEach { Files.deleteIfExists(it) }
        deleteTree(folder)
        val joined = root.resolve(EvidenceFolders.JOINED).resolve(folder.name)
        if (Files.isDirectory(joined, LinkOption.NOFOLLOW_LINKS)) deleteTree(joined)
    }

    override fun keep(
        runId: RunId,
        kept: Boolean,
    ) {
        val folder = root.resolve(ArtifactPaths.requireSafeRunId(runId))
        require(Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) { "No evidence folder for ${runId.value} in $root" }
        val marker = folder.resolve(KEEP_MARKER)
        if (kept) {
            Files.writeString(
                marker,
                "kept by the owner; petek clean and the evidence limits leave this run\n",
            )
        } else {
            Files.deleteIfExists(marker)
        }
    }

    private fun runFolders(): List<Path> =
        if (!Files.isDirectory(root)) {
            emptyList()
        } else {
            root.listDirectoryEntries().filter { entry ->
                RUN_FOLDER.matches(entry.name) && entry.isDirectory(LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(entry)
            }
        }

    /** The scenario-named links (`<runId>_<slug>`) that point at [folder]. */
    private fun aliasesOf(folder: Path): List<Path> =
        root.listDirectoryEntries().filter { entry ->
            Files.isSymbolicLink(entry) &&
                // A relative target counts from the link's own folder, not from where Pətək was started.
                runCatching { entry.parent.resolve(Files.readSymbolicLink(entry)).normalize() == folder }.getOrDefault(false)
        }

    private fun sizeOf(directory: Path): Long {
        var total = 0L
        Files.walkFileTree(
            directory,
            object : SimpleFileVisitor<Path>() {
                override fun visitFile(
                    file: Path,
                    attrs: BasicFileAttributes,
                ): FileVisitResult {
                    if (attrs.isRegularFile) total += attrs.size()
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(
                    file: Path,
                    exc: IOException,
                ): FileVisitResult = FileVisitResult.CONTINUE
            },
        )
        return total
    }

    private fun deleteTree(directory: Path) {
        Files.walkFileTree(
            directory,
            object : SimpleFileVisitor<Path>() {
                override fun visitFile(
                    file: Path,
                    attrs: BasicFileAttributes,
                ): FileVisitResult {
                    Files.delete(file)
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(
                    dir: Path,
                    exc: IOException?,
                ): FileVisitResult {
                    if (exc != null) throw exc
                    Files.delete(dir)
                    return FileVisitResult.CONTINUE
                }
            },
        )
    }

    companion object {
        const val KEEP_MARKER = ".petek-keep"

        /** Run ids as the runner makes them (`run_…`); other folders (`logs`, explorations) are not runs. */
        private val RUN_FOLDER = Regex("run_[A-Za-z0-9_.-]+")
    }
}
