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

package az.petek.core.sqlite

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.sqlite.SQLiteConnection
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class SqliteDatabaseTest {
    private object Items : Table("items") {
        val id = integer("id")
        val name = varchar("name", 64)
        override val primaryKey = PrimaryKey(id)
    }

    @Test
    fun `looking for a table never creates or changes a file`(
        @TempDir dir: Path,
    ) = runBlocking<Unit> {
        val database = dir.resolve("petek.db")
        SqliteDatabase.open(database).use { it.createMissing(Items) }
        val text = Files.writeString(dir.resolve("notes.txt"), "not a database, but long enough to be looked into ".repeat(20))

        SqliteDatabase.hasTable(database, "items") shouldBe true
        SqliteDatabase.hasTable(database, "run") shouldBe false
        SqliteDatabase.hasTable(text, "items") shouldBe false
        SqliteDatabase.hasTable(dir, "items") shouldBe false
        SqliteDatabase.hasTable(dir.resolve("missing.db"), "items") shouldBe false
        Files.exists(dir.resolve("missing.db")) shouldBe false
        // The database is in WAL mode, as Pətək's are: reading one must leave no log files beside it.
        Files.list(dir).use { files -> files.map { it.fileName.toString() }.sorted().toList() } shouldBe listOf("notes.txt", "petek.db")
    }

    @Test
    fun `a copy holds what was committed, also while somebody writes, and the original stays as it is`(
        @TempDir dir: Path,
    ) = runBlocking<Unit> {
        val database = dir.resolve("petek.db")
        SqliteDatabase.open(database).use { db ->
            db.createMissing(Items)
            db.write {
                Items.insert {
                    it[id] = 1
                    it[name] = "committed"
                }
            }
            val before = Files.readAllBytes(database)

            db.write {
                Items.insert {
                    it[id] = 2
                    it[name] = "not yet"
                }
                SqliteDatabase.copy(database, dir.resolve("copy.db"))
            }

            Files.readAllBytes(database) contentEquals before shouldBe true
        }
        SqliteDatabase.open(dir.resolve("copy.db")).use { copy ->
            copy.read { Items.selectAll().map { it[Items.name] } } shouldBe listOf("committed")
        }
    }

    @Test
    fun `concurrent writers are serialized and every row is stored`(
        @TempDir dir: Path,
    ) = runBlocking<Unit> {
        SqliteDatabase.open(dir.resolve("nested/petek.db")).use { db ->
            db.createMissing(Items)
            (1..200)
                .map { i ->
                    async {
                        db.write {
                            Items.insert {
                                it[id] = i
                                it[name] = "item-$i"
                            }
                        }
                    }
                }.awaitAll()
            db.read { Items.selectAll().count() } shouldBe 200L
        }
    }

    @Test
    fun `a failing write is rolled back and the writer keeps serving later writes`(
        @TempDir dir: Path,
    ) = runBlocking<Unit> {
        SqliteDatabase.open(dir.resolve("petek.db")).use { db ->
            db.createMissing(Items)

            shouldThrow<IllegalStateException> {
                db.write {
                    Items.insert {
                        it[id] = 1
                        it[name] = "half-written"
                    }
                    error("boom")
                }
            }
            db.write {
                Items.insert {
                    it[id] = 2
                    it[name] = "stored"
                }
            }

            db.read { Items.selectAll().map { it[Items.name] } } shouldBe listOf("stored")
        }
    }

    @Test
    fun `a write that reads first is not broken by a schema statement on another thread`(
        @TempDir dir: Path,
    ) = runBlocking<Unit> {
        SqliteDatabase.open(dir.resolve("petek.db")).use { db ->
            db.createMissing(Items)
            // The start-up race the panel once lost on CI: the writer numbers a row (a read) while a repository being
            // constructed runs its schema statements on the caller's thread. With a deferred write transaction the
            // writer's snapshot went stale and SQLite refused the insert at once (SQLITE_BUSY_SNAPSHOT).
            val writerReading = CountDownLatch(1)
            val setUpDone = CountDownLatch(1)
            val attempts = AtomicInteger()
            val setUp =
                thread(name = "constructor") {
                    writerReading.await()
                    db.setUp {
                        exec("CREATE INDEX IF NOT EXISTS items_name ON items (name)")
                        Items.insert {
                            it[id] = 1
                            it[name] = "from-set-up"
                        }
                    }
                    setUpDone.countDown()
                }

            db.write {
                attempts.incrementAndGet()
                val next = (Items.selectAll().count() + 1).toInt()
                writerReading.countDown()
                // With the lock taken up front the constructor waits for this transaction and the latch times out,
                // which is the point; a deferred transaction would let the constructor commit first.
                setUpDone.await(1, TimeUnit.SECONDS)
                Items.insert {
                    it[id] = next + 1
                    it[name] = "from-writer"
                }
            }
            setUp.join()

            db.read { Items.selectAll().map { it[Items.name] }.sorted() } shouldBe listOf("from-set-up", "from-writer")
            // Exposed retries a failed transaction, which hid the refusal locally; the block must have run once.
            attempts.get() shouldBe 1
        }
    }

    @Test
    fun `reads and writes reuse their connections instead of opening the file again each time`(
        @TempDir dir: Path,
    ) = runBlocking<Unit> {
        SqliteDatabase.open(dir.resolve("petek.db")).use { db ->
            db.createMissing(Items)

            val readers = (1..3).map { db.read { physical() } }
            val writers = (1..3).map { db.write { physical() } }

            readers.distinct().size shouldBe 1
            writers.distinct().size shouldBe 1
            // A reused connection keeps its settings: the write lock is still taken up front, foreign keys still on.
            db.read { pragma("foreign_keys") } shouldBe "1"
            db.write { pragma("foreign_keys") } shouldBe "1"
        }
    }

    @Test
    fun `closing the database closes the connections it kept`(
        @TempDir dir: Path,
    ) = runBlocking<Unit> {
        val db = SqliteDatabase.open(dir.resolve("petek.db"))
        db.createMissing(Items)
        val reader = db.read { physical() }
        val writer = db.write { physical() }

        db.close()

        reader.isClosed shouldBe true
        writer.isClosed shouldBe true
    }

    private fun JdbcTransaction.physical(): SQLiteConnection = (connection.connection as Connection).unwrap(SQLiteConnection::class.java)

    private fun JdbcTransaction.pragma(name: String): String? =
        exec("PRAGMA $name") { rows -> if (rows.next()) rows.getString(1) else null }

    @Test
    fun `creating tables twice is harmless`(
        @TempDir dir: Path,
    ) {
        SqliteDatabase.open(dir.resolve("petek.db")).use { db ->
            db.createMissing(Items)
            db.createMissing(Items)
        }
    }

    private object ItemsV2 : Table("items") {
        val id = integer("id")
        val name = varchar("name", 64)
        val workspace = text("workspace_id").default("local")
        val note = text("note").nullable()
        override val primaryKey = PrimaryKey(id)
    }

    private object ItemsIndexed : Table("items") {
        val id = integer("id")
        val name = varchar("name", 64)
        override val primaryKey = PrimaryKey(id)

        init {
            index(false, name)
        }
    }

    private object ItemsWithRequiredColumn : Table("items") {
        val id = integer("id")
        val required = text("required")
        override val primaryKey = PrimaryKey(id)
    }

    @Test
    fun `a column a newer version declares is added to a table an older one created, keeping its rows`(
        @TempDir dir: Path,
    ) = runBlocking<Unit> {
        SqliteDatabase.open(dir.resolve("petek.db")).use { db ->
            db.createMissing(Items)
            db.write {
                Items.insert {
                    it[id] = 1
                    it[name] = "old"
                }
            }

            db.createMissing(ItemsV2)
            db.createMissing(ItemsV2)

            val row = db.read { ItemsV2.selectAll().single() }
            row[ItemsV2.name] shouldBe "old"
            row[ItemsV2.workspace] shouldBe "local"
            row[ItemsV2.note] shouldBe null
        }
    }

    @Test
    fun `an index a newer version declares is added to a table an older one created`(
        @TempDir dir: Path,
    ) = runBlocking<Unit> {
        SqliteDatabase.open(dir.resolve("petek.db")).use { db ->
            db.createMissing(Items)

            db.createMissing(ItemsIndexed)
            db.createMissing(ItemsIndexed)

            val indexes = mutableListOf<String>()
            val declared =
                db.read {
                    exec("PRAGMA index_list(\"items\")") { rows -> while (rows.next()) indexes += rows.getString("name") }
                    ItemsIndexed.indices.single().indexName
                }
            indexes shouldContain declared
        }
    }

    @Test
    fun `a required column without a default is refused instead of breaking an existing table`(
        @TempDir dir: Path,
    ) {
        SqliteDatabase.open(dir.resolve("petek.db")).use { db ->
            db.createMissing(Items)

            shouldThrow<IllegalArgumentException> { db.createMissing(ItemsWithRequiredColumn) }.message shouldBe
                "column items.required cannot be added to an existing table: it needs a default"
        }
    }

    @Test
    fun `a vacuum leaves nothing overwritten or deleted in the files and keeps every row`(
        @TempDir dir: Path,
    ) = runBlocking<Unit> {
        SqliteDatabase.open(dir.resolve("petek.db")).use { db ->
            db.createMissing(Items)
            db.write {
                (1..20).forEach { i ->
                    Items.insert {
                        it[id] = i
                        it[name] = "first-value-$i"
                    }
                }
            }
            db.write { Items.update({ Items.id eq 1 }) { it[name] = "a longer value, so the row is moved" } }
            db.write { Items.deleteWhere { Items.id eq 2 } }
            databaseFiles(dir) shouldContain "first-value-1;"
            databaseFiles(dir) shouldContain "first-value-2;"

            db.vacuum()

            databaseFiles(dir) shouldNotContain "first-value-1;"
            databaseFiles(dir) shouldNotContain "first-value-2;"
            db.read { Items.selectAll().count() } shouldBe 19L
            db.read { Items.selectAll().where { Items.id eq 1 }.single()[Items.name] } shouldBe "a longer value, so the row is moved"
        }
    }

    /** Everything in [dir]'s files (the database and its log), as text, each value followed by `;` to tell 1 from 10. */
    private fun databaseFiles(dir: Path): String =
        Files.walk(dir).use { files ->
            files
                .filter(Files::isRegularFile)
                .toList()
                .joinToString("\n") { String(Files.readAllBytes(it), Charsets.ISO_8859_1) }
                .replace(Regex("first-value-\\d+")) { "${it.value};" }
        }
}
