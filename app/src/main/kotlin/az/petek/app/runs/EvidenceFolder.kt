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

import az.petek.core.error.PetekException
import az.petek.core.ids.RunId
import az.petek.core.sqlite.SqliteDatabase
import az.petek.evidence.domain.ReleaseNames
import az.petek.evidence.infrastructure.FileSystemArtifactStore
import az.petek.evidence.infrastructure.SqliteEvidenceStore
import az.petek.reporting.application.JoinReportsUseCase
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.sql.SQLException
import kotlin.io.path.listDirectoryEntries

/**
 * Another run's evidence, named as `<folder>` or `<folder>@<run id>`: the folder a second run was given in
 * `PETEK_EVIDENCE_DIR`, or the database file when `PETEK_DB` put it elsewhere (its run folders are then looked for beside
 * it). The store itself is only read: what is worked with is a copy of its database, since an older Pətək's one has to be
 * brought up to date first and another run may be writing to it. A mistyped folder is refused, never created.
 */
class EvidenceFolder private constructor(
    val folder: Path,
    private val databaseFile: Path,
    private val runId: RunId?,
) {
    /** The run to join and the temporary copy it is read from; [close] deletes the copy. */
    class Opened internal constructor(
        val source: JoinReportsUseCase.Source,
        private val database: SqliteDatabase,
        private val directory: Path,
    ) : AutoCloseable {
        override fun close() {
            database.close()
            deleteCopy(directory)
        }
    }

    fun open(): Opened {
        // Only this user can read a temporary directory; the copy holds everything the evidence does.
        val directory = Files.createTempDirectory("petek-join-")
        var database: SqliteDatabase? = null
        try {
            val copy = directory.resolve(DATABASE)
            SqliteDatabase.copy(databaseFile, copy)
            database = SqliteDatabase.open(copy)
            val store = SqliteEvidenceStore(database)
            return Opened(JoinReportsUseCase.Source(folder, store, store, FileSystemArtifactStore(folder), runId), database, directory)
        } catch (e: Exception) {
            database?.close()
            deleteCopy(directory)
            // Also a database of another program that happens to have a table of the same name.
            throw PetekException("The evidence in $folder cannot be read: ${e.message}", e)
        }
    }

    companion object {
        private const val DATABASE = "petek.db"
        private const val RUN_TABLE = "run"

        fun of(
            text: String,
            resolve: (Path) -> Path,
        ): EvidenceFolder {
            val whole = pathOf(text, resolve)
            // A folder may be called `old@run_1` itself.
            val named = if (Files.exists(whole)) null else text.substringAfterLast('@', "").takeIf(ReleaseNames.RUN_ID::matches)
            val path = if (named == null) whole else pathOf(text.substringBeforeLast('@'), resolve)
            val file = if (Files.isDirectory(path)) path.resolve(DATABASE) else path
            val ours =
                try {
                    SqliteDatabase.hasTable(file, RUN_TABLE)
                } catch (e: SQLException) {
                    throw PetekException("The evidence in $path cannot be read: ${e.message}", e)
                }
            if (!ours) {
                throw PetekException(
                    "No Pətək evidence in $path: give the folder of the other run's PETEK_EVIDENCE_DIR (it holds $DATABASE), " +
                        "or its PETEK_DB file.",
                )
            }
            return EvidenceFolder(if (file == path) path.toAbsolutePath().parent else path, file, named?.let(::RunId))
        }

        private fun pathOf(
            text: String,
            resolve: (Path) -> Path,
        ): Path =
            try {
                resolve(Path.of(text))
            } catch (_: InvalidPathException) {
                throw PetekException("'$text' is not a folder's path.")
            }

        private fun deleteCopy(directory: Path) {
            directory.listDirectoryEntries().forEach { Files.deleteIfExists(it) }
            Files.deleteIfExists(directory)
        }
    }
}
