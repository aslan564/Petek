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

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.core.DatabaseConfig
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.sqlite.SQLiteConfig
import org.sqlite.SQLiteDataSource
import org.sqlite.SQLiteErrorCode
import org.sqlite.SQLiteException
import org.sqlite.javax.SQLiteConnectionPoolDataSource
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.SQLException
import java.util.concurrent.Executors
import javax.sql.DataSource

/**
 * One SQLite database file shared by the feature repositories of a process.
 * Writes are serialized on a single dedicated thread (SQLite allows one writer); reads run on [Dispatchers.IO]
 * and see a consistent snapshot thanks to WAL mode. Both keep their connections open between transactions
 * ([SqliteConnectionPool]: a few for reads, one or two for writes) instead of opening the file for each one.
 *
 * Write transactions open with `BEGIN IMMEDIATE`: the write lock is taken before the first statement, so a
 * transaction that reads and then writes (numbering a version, checking a row exists) never holds a snapshot that a
 * schema statement on another thread makes stale — SQLite refuses such an upgrade at once (`SQLITE_BUSY_SNAPSHOT`),
 * the busy timeout does not apply to it. Read transactions stay deferred and never take the lock.
 */
class SqliteDatabase private constructor(
    val path: Path,
    /** Read connections (deferred transactions). Also what raw SQL in tests goes through. */
    val database: Database,
    /** Write connections (`BEGIN IMMEDIATE`, waits [BUSY_TIMEOUT_MILLIS] for the lock). */
    private val writable: Database,
    /** Where [writable] takes its connections; [vacuum] takes one of its own, outside any transaction. */
    private val writableSource: SQLiteDataSource,
    /** The connections [database] and [writable] keep open; closed with the database. */
    private val pools: List<SqliteConnectionPool>,
) : AutoCloseable {
    private val writerExecutor =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "petek-sqlite-writer").apply { isDaemon = true }
        }
    private val writer = writerExecutor.asCoroutineDispatcher()

    /** Runs [block] in a write transaction on the single writer thread. */
    suspend fun <T> write(block: JdbcTransaction.() -> T): T = withContext(writer) { transaction(writable) { block() } }

    /** Runs [block] in a read transaction. */
    suspend fun <T> read(block: JdbcTransaction.() -> T): T = withContext(Dispatchers.IO) { transaction(database) { block() } }

    /**
     * Creates missing tables and indexes and adds columns and indexes a newer Pətək declares to tables an older one
     * created (idempotent). Called once per repository at start-up. An added column must be nullable or have a default,
     * as SQLite's `ALTER TABLE ... ADD COLUMN` requires. A unique index declared later is not added to an existing
     * table: rows an older version wrote may break it, so that takes a migration of its own.
     */
    fun createMissing(vararg tables: Table) {
        setUp {
            SchemaUtils.create(*tables)
            tables.forEach { table ->
                addMissingColumns(table)
                addMissingIndexes(table)
            }
        }
    }

    private fun JdbcTransaction.addMissingIndexes(table: Table) {
        val existing = mutableSetOf<String>()
        exec("PRAGMA index_list(\"${table.tableName}\")") { rows ->
            while (rows.next()) existing += rows.getString("name").lowercase()
        }
        table.indices
            .filter { !it.unique && it.indexName.lowercase() !in existing }
            .forEach { index -> index.createStatement().forEach { exec(it) } }
    }

    private fun JdbcTransaction.addMissingColumns(table: Table) {
        val existing = mutableSetOf<String>()
        exec("PRAGMA table_info(\"${table.tableName}\")") { rows ->
            while (rows.next()) existing += rows.getString("name").lowercase()
        }
        table.columns
            .filter { it.name.lowercase() !in existing }
            .forEach { column ->
                require(column.columnType.nullable || column.defaultValueFun != null) {
                    "column ${table.tableName}.${column.name} cannot be added to an existing table: it needs a default"
                }
                exec("ALTER TABLE \"${table.tableName}\" ADD COLUMN ${column.descriptionDdl()}")
            }
    }

    /**
     * Runs [block] in a write transaction on the calling thread: for the schema statements a repository runs when it
     * is constructed (indexes, triggers), which cannot suspend. It takes the write lock like [write] does, so it waits
     * for a write in progress instead of making that write fail.
     */
    fun <T> setUp(block: JdbcTransaction.() -> T): T = transaction(writable) { block() }

    /**
     * Rebuilds the database file (`VACUUM`) and then empties its write-ahead log (`wal_checkpoint(TRUNCATE)`), so that
     * neither keeps in its free space what was deleted or overwritten before: for a migration that removes what an
     * earlier release should not have stored. An update or delete leaves the old bytes in the file (SQLite's
     * `secure_delete` is off), and only a rebuild drops all of them. Blocking, for start-up like [setUp]; it runs on a
     * connection of its own outside any transaction, as SQLite requires, and waits for the write lock like a write does.
     * A reader on another connection that keeps the log busy only puts off emptying it to the next checkpoint.
     */
    fun vacuum() {
        writableSource.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("VACUUM")
                statement.execute("PRAGMA wal_checkpoint(TRUNCATE)")
            }
        }
    }

    override fun close() {
        writer.close()
        pools.forEach { it.close() }
    }

    companion object {
        /** How long a connection waits for the write lock before giving up. */
        const val BUSY_TIMEOUT_MILLIS = 10_000

        /** Read connections kept open; more concurrent readers open extra ones for the moment. */
        private const val IDLE_READERS = 4

        /** Write connections kept open: the writer thread's, and one for a [setUp] on another thread. */
        private const val IDLE_WRITERS = 2

        /**
         * Whether [path] is a database with the table [table]; false for a missing file and one that is no database. Only
         * reads.
         *
         * @throws SQLException when it is a database that cannot be read now.
         */
        fun hasTable(
            path: Path,
            table: String,
        ): Boolean {
            if (!Files.isRegularFile(path)) return false
            return try {
                reading(path) { connection ->
                    connection.prepareStatement("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?").use { statement ->
                        statement.setString(1, table)
                        statement.executeQuery().use { it.next() }
                    }
                }
            } catch (e: SQLiteException) {
                if (e.resultCode == SQLiteErrorCode.SQLITE_NOTADB) false else throw e
            }
        }

        /**
         * Copies the database [path] as it stands to the new file [copy], also while another process writes to it. What an
         * older Pətək wrote can then be opened, and brought up to date, without touching the original.
         */
        fun copy(
            path: Path,
            copy: Path,
        ) {
            reading(path) { connection ->
                connection.prepareStatement("VACUUM INTO ?").use { statement ->
                    statement.setString(1, copy.toAbsolutePath().toString())
                    statement.execute()
                }
            }
        }

        /**
         * To read a database in WAL mode SQLite puts two small files beside it and leaves them there, or fails in a folder
         * nobody can write to (a CI artifact, a read-only mount). While nobody writes there is no log file, and the database
         * is read as one that does not change, which needs neither.
         */
        private fun <T> reading(
            path: Path,
            block: (Connection) -> T,
        ): T {
            val file = path.toAbsolutePath()
            val inUse = listOf("-wal", "-journal").any { Files.exists(file.resolveSibling("${file.fileName}$it")) }
            return readOnly(if (inUse) "jdbc:sqlite:$file" else "jdbc:sqlite:${file.toUri()}?immutable=1").use(block)
        }

        private fun readOnly(url: String): Connection =
            SQLiteConfig()
                .apply {
                    setReadOnly(true)
                    setBusyTimeout(BUSY_TIMEOUT_MILLIS)
                }.createConnection(url)

        fun open(path: Path): SqliteDatabase {
            path.toAbsolutePath().parent?.let { Files.createDirectories(it) }
            val url = "jdbc:sqlite:${path.toAbsolutePath()}"
            val writableSource = dataSource(url, SQLiteConfig.TransactionMode.IMMEDIATE)
            val readers = SqliteConnectionPool(dataSource(url, SQLiteConfig.TransactionMode.DEFERRED), IDLE_READERS)
            val writers = SqliteConnectionPool(writableSource, IDLE_WRITERS)
            return SqliteDatabase(
                path,
                database = connect(readers),
                writable = connect(writers),
                writableSource = writableSource,
                pools = listOf(readers, writers),
            )
        }

        private fun dataSource(
            url: String,
            mode: SQLiteConfig.TransactionMode,
        ): SQLiteConnectionPoolDataSource {
            val config =
                SQLiteConfig().apply {
                    setJournalMode(SQLiteConfig.JournalMode.WAL)
                    setBusyTimeout(BUSY_TIMEOUT_MILLIS)
                    enforceForeignKeys(true)
                    setSynchronous(SQLiteConfig.SynchronousMode.NORMAL)
                    setTransactionMode(mode)
                }
            return SQLiteConnectionPoolDataSource(config).apply { setUrl(url) }
        }

        private fun connect(source: DataSource): Database =
            Database.connect(
                datasource = source,
                databaseConfig =
                    DatabaseConfig {
                        defaultIsolationLevel = Connection.TRANSACTION_SERIALIZABLE
                    },
            )
    }
}
