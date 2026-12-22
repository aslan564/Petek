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

import az.petek.core.ids.IdGenerator
import az.petek.core.ids.RunId
import az.petek.core.ids.StepId
import az.petek.core.ids.UuidV7IdGenerator
import az.petek.core.security.SensitiveText
import az.petek.evidence.domain.ArtifactRecord
import az.petek.evidence.domain.ArtifactStore
import az.petek.evidence.domain.ArtifactType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/**
 * Stores evidence files under `<root>/<runId>/<owner>/<seq>-<type>.<ext>`, e.g. `run_…/a07/0003-screenshot.jpg` (a JPEG
 * picture is `.jpg`, a PNG one `.png`),
 * and returns their [ArtifactRecord] (the caller records it with the evidence recorder).
 *
 * - `seq` is a per-(run, owner) counter, safe under concurrent writers. It continues after the files already on
 *   disk, and a file name that is already taken is skipped, so earlier evidence is never overwritten (by a
 *   restarted process, or by a second store over the same root). One store per root and process is expected: two
 *   stores racing for the very same name in the same instant remain the only case the check cannot close.
 * - Each file is written to a temporary sibling and then moved into place with an atomic move, so readers see
 *   either nothing or the complete file. Blocking I/O runs on [Dispatchers.IO].
 * - Text evidence (accessibility tree, DOM, mail, HTTP and oracle answers, prompts, logs) is written with
 *   [SensitiveText] applied, so a link's token never lands on disk; pictures are written byte for byte.
 * - `owner` is sanitized to `[A-Za-z0-9_-]` and run ids must be safe directory names; [resolve] rejects any
 *   recorded path that would leave [root].
 *
 * @param root the evidence root directory; created on demand.
 * @param ids source of artifact ids (inject the process-wide generator; tests pass a deterministic one).
 */
class FileSystemArtifactStore(
    root: Path,
    private val ids: IdGenerator = UuidV7IdGenerator(),
) : ArtifactStore {
    private val root: Path = root.toAbsolutePath().normalize()
    private val counters = ConcurrentHashMap<Path, AtomicInteger>()

    override suspend fun write(
        runId: RunId,
        stepId: StepId,
        owner: String,
        type: ArtifactType,
        bytes: ByteArray,
    ): ArtifactRecord =
        withContext(Dispatchers.IO) {
            val runDirectory = ArtifactPaths.requireSafeRunId(runId)
            val ownerDirectory = ArtifactPaths.sanitizeOwner(owner)
            val directory = root.resolve(runDirectory).resolve(ownerDirectory)
            Files.createDirectories(directory)
            val stored = if (type in TEXT_TYPES) masked(bytes) else bytes
            val fileName = nextFreeFileName(directory, type, ArtifactPaths.extensionOf(type, stored))
            writeAtomically(directory, fileName, stored)
            ArtifactRecord(
                artifactId = ids.artifactId(),
                runId = runId,
                stepId = stepId,
                type = type,
                relativePath = ArtifactPaths.relativePath(runDirectory, ownerDirectory, fileName),
                sha256 = sha256Hex(stored),
                sizeBytes = stored.size.toLong(),
            )
        }

    override fun resolve(record: ArtifactRecord): Path = ArtifactPaths.resolveInside(root, record.relativePath)

    override fun runDirectory(runId: RunId): Path = root.resolve(ArtifactPaths.requireSafeRunId(runId))

    override fun label(
        runId: RunId,
        campaignName: String,
    ) {
        val id = ArtifactPaths.requireSafeRunId(runId)
        val directory = root.resolve(id)
        Files.createDirectories(directory)
        Files.writeString(directory.resolve("campaign.name"), campaignName)
        val slug =
            campaignName
                .lowercase()
                .replace(UNSAFE_NAME, "_")
                .trim('_')
                .take(MAX_SLUG)
        if (slug.isEmpty()) return
        val alias = "${id}_$slug"
        if (!ALIAS.matches(alias)) return
        val link = root.resolve(alias)
        if (Files.exists(link, LinkOption.NOFOLLOW_LINKS)) return
        try {
            Files.createSymbolicLink(link, directory.toAbsolutePath())
        } catch (_: Exception) {
            // The name file inside the run directory still names the scenario.
        }
    }

    /**
     * The next sequence number whose file name is still free. An atomic move silently replaces an existing target
     * on POSIX, so a name that is already taken (by another store over the same root, or by an owner directory that
     * a case-insensitive file system folds into this one) is skipped instead of overwritten.
     */
    private fun nextFreeFileName(
        directory: Path,
        type: ArtifactType,
        extension: String,
    ): String {
        while (true) {
            val fileName = ArtifactPaths.fileName(nextSeq(directory), type, extension)
            // exists() is false when existence cannot be determined; the write then fails with the real I/O error.
            if (!directory.resolve(fileName).exists(LinkOption.NOFOLLOW_LINKS)) return fileName
        }
    }

    /** The first call per directory scans it once, so numbering resumes after files written by earlier processes. */
    private fun nextSeq(directory: Path): Int =
        counters.computeIfAbsent(directory) { AtomicInteger(highestSeqOnDisk(it)) }.incrementAndGet()

    private fun highestSeqOnDisk(directory: Path): Int =
        if (directory.exists()) {
            directory.listDirectoryEntries().maxOfOrNull { ArtifactPaths.seqOf(it.name) ?: 0 } ?: 0
        } else {
            0
        }

    private fun writeAtomically(
        directory: Path,
        fileName: String,
        bytes: ByteArray,
    ) {
        val temporary = directory.resolve(".$fileName.${UUID.randomUUID()}.tmp")
        try {
            Files.write(temporary, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
            Files.move(temporary, directory.resolve(fileName), StandardCopyOption.ATOMIC_MOVE)
        } catch (failure: Throwable) {
            // Clean up, but never let a failed cleanup hide the error that explains the lost artifact.
            runCatching { Files.deleteIfExists(temporary) }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
    }

    /** [bytes] with [SensitiveText] applied, or the very same bytes when there was nothing to mask. */
    private fun masked(bytes: ByteArray): ByteArray {
        val text = bytes.decodeToString()
        val scrubbed = SensitiveText.scrub(text)
        return if (scrubbed == text) bytes else scrubbed.toByteArray()
    }

    private fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

    private companion object {
        /** Text evidence passes [SensitiveText] before it is written; pictures are kept byte for byte. */
        val TEXT_TYPES =
            setOf(
                ArtifactType.A11Y,
                ArtifactType.DOM,
                ArtifactType.HTTP,
                ArtifactType.MAIL,
                ArtifactType.ORACLE,
                ArtifactType.DB,
                ArtifactType.PROMPT,
                ArtifactType.LOG,
            )
        val UNSAFE_NAME = Regex("[^a-z0-9_.-]")
        val ALIAS = Regex("[A-Za-z0-9][A-Za-z0-9_.-]*")
        const val MAX_SLUG = 40
    }
}
