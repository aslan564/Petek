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

package az.petek.browser.infrastructure

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration

/**
 * One dedicated thread that owns a Playwright instance and everything created from it (AGENTS.md rule 9:
 * Playwright Java is not thread-safe, and its objects must be used from the thread that created them).
 * Callers on any coroutine hand blocks to the thread with [run]; blocks execute one at a time in submission order.
 *
 * A cancelled caller stops waiting at once, so a step timeout or the watchdog is never held up by a browser call.
 * A block that has not started yet is then skipped; one that already started finishes on the thread (Playwright
 * calls are not interruptible without corrupting its connection), and its own timeout bounds how long that takes.
 * The thread is a daemon so a forgotten session never keeps the JVM alive.
 *
 * Not every Playwright call has a timeout: a question to a page whose own code never ends is never answered, and everything
 * after it, closing the session included, would wait for ever. So a block that runs longer than [limit] is broken off:
 * [breakOff] is called from another thread and has to make the block fail.
 *
 * Its stack is large: while requests are routed, Playwright 1.63 answers the next one from within the one before
 * (`BrowserContextImpl.handleRoute` waits for `updateInterceptionPatterns`), so a page that asks for some hundreds of files at
 * once runs out of an ordinary stack. Memory is taken only as deep as it gets, and kept until the thread ends.
 */
internal class ConfinedThread(
    val name: String,
    private val limit: Duration = Duration.INFINITE,
) : AutoCloseable {
    /** Makes the block that runs now fail. Called from a thread of its own, so it must not touch the thread's objects. */
    @Volatile
    var breakOff: () -> Unit = {}

    /** How many blocks were handed over so far; a block's number is its place among them. */
    private val submitted = AtomicLong()

    /** The number of the block that runs now, 0 when none does. */
    @Volatile
    private var running = 0L

    private val executor: ExecutorService =
        Executors.newSingleThreadExecutor { runnable -> Thread(null, runnable, name, STACK_BYTES).apply { isDaemon = true } }

    /**
     * Runs [block] on the thread. Throws [RejectedExecutionException] once the thread is [close]d. [extra] is what the block
     * itself waits at most, on top of the thread's [limit].
     */
    suspend fun <T> run(
        extra: Duration = Duration.ZERO,
        block: () -> T,
    ): T = submit(limit + extra, block).await()

    /** Like [run], but the caller keeps waiting even when cancelled; used for releasing resources. */
    suspend fun <T> runToCompletion(block: () -> T): T {
        val result = submit(limit, block)
        return withContext(NonCancellable) { result.await() }
    }

    /**
     * Breaks off a block handed over before this call that still runs [after] it, for a thread about to be closed; the blocks
     * handed over later are left alone.
     */
    fun breakOffWhatRuns(after: Duration) {
        val last = submitted.get()
        WATCH.schedule({ if (running in 1..last) breakOff() }, after.inWholeMilliseconds, TimeUnit.MILLISECONDS)
    }

    /**
     * Lets queued blocks finish and ends the thread, waiting briefly for it so that a closed session leaves no
     * thread behind. Blocks submitted afterwards are rejected. Blocking; must not be called from the thread itself.
     */
    override fun close() {
        executor.shutdown()
        executor.awaitTermination(TERMINATION_WAIT_SECONDS, TimeUnit.SECONDS)
    }

    private fun <T> submit(
        limit: Duration,
        block: () -> T,
    ): CompletableFuture<T> {
        val number = submitted.incrementAndGet()
        return CompletableFuture.supplyAsync({ watched(number, limit, block) }, executor)
    }

    private fun <T> watched(
        number: Long,
        limit: Duration,
        block: () -> T,
    ): T {
        running = number
        val watch =
            if (limit.isInfinite()) {
                null
            } else {
                WATCH.schedule({ if (running == number) breakOff() }, limit.inWholeMilliseconds, TimeUnit.MILLISECONDS)
            }
        try {
            return block()
        } finally {
            running = 0
            watch?.cancel(false)
        }
    }

    private companion object {
        const val TERMINATION_WAIT_SECONDS = 5L

        /** Looks after the blocks of every thread; it only ever ends a process, so one thread is enough. */
        val WATCH =
            ScheduledThreadPoolExecutor(1) { runnable -> Thread(runnable, "browser-watch").apply { isDaemon = true } }
                .apply { removeOnCancelPolicy = true }
        const val STACK_BYTES = 64L * 1024 * 1024
    }
}
