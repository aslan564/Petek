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

import org.sqlite.javax.SQLiteConnectionPoolDataSource
import java.io.PrintWriter
import java.sql.Connection
import java.sql.SQLException
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicInteger
import java.util.logging.Logger
import javax.sql.ConnectionEvent
import javax.sql.ConnectionEventListener
import javax.sql.DataSource
import javax.sql.PooledConnection

/**
 * Keeps up to [maxIdle] open SQLite connections of [source] for the next transaction, so a read or a write does not
 * open the file and apply its settings (WAL, busy timeout, foreign keys) again each time. Uses the driver's own
 * pooled connections: closing the handle a caller got rolls back what it left open, turns auto-commit back on and
 * hands the connection back here. More callers at once than [maxIdle] get connections of their own, closed when they
 * are done; a connection that failed is closed, never reused. [close] closes the kept ones.
 */
internal class SqliteConnectionPool(
    private val source: SQLiteConnectionPoolDataSource,
    private val maxIdle: Int,
) : DataSource,
    AutoCloseable {
    private val idle = ConcurrentLinkedDeque<PooledConnection>()
    private val idleCount = AtomicInteger()

    @Volatile
    private var closed = false

    private val listener =
        object : ConnectionEventListener {
            override fun connectionClosed(event: ConnectionEvent) = release(event.source as PooledConnection)

            override fun connectionErrorOccurred(event: ConnectionEvent) = discard(event.source as PooledConnection)
        }

    override fun getConnection(): Connection {
        if (closed) throw SQLException("the database is closed")
        val kept = idle.pollFirst()?.also { idleCount.decrementAndGet() }
        val pooled = kept ?: source.pooledConnection.also { it.addConnectionEventListener(listener) }
        return pooled.connection
    }

    override fun getConnection(
        username: String?,
        password: String?,
    ): Connection = connection

    private fun release(pooled: PooledConnection) {
        if (!closed && idleCount.incrementAndGet() <= maxIdle) {
            // Most recently used first: a sequential caller keeps getting the same warm connection.
            idle.offerFirst(pooled)
            // [close] may have drained the deque between the check and the offer: take it back out then.
            if (closed && idle.remove(pooled)) {
                idleCount.decrementAndGet()
                discard(pooled)
            }
        } else {
            idleCount.decrementAndGet()
            discard(pooled)
        }
    }

    private fun discard(pooled: PooledConnection) {
        try {
            pooled.close()
        } catch (_: SQLException) {
            // Already broken; nothing more to release.
        }
    }

    override fun close() {
        closed = true
        while (true) {
            val pooled = idle.pollFirst() ?: break
            idleCount.decrementAndGet()
            discard(pooled)
        }
    }

    override fun getLogWriter(): PrintWriter? = source.logWriter

    override fun setLogWriter(out: PrintWriter?) {
        source.logWriter = out
    }

    override fun setLoginTimeout(seconds: Int) {
        source.loginTimeout = seconds
    }

    override fun getLoginTimeout(): Int = source.loginTimeout

    override fun getParentLogger(): Logger = source.parentLogger

    override fun <T> unwrap(iface: Class<T>): T =
        if (iface.isInstance(this)) iface.cast(this) else throw SQLException("not a wrapper for $iface")

    override fun isWrapperFor(iface: Class<*>): Boolean = iface.isInstance(this)
}
