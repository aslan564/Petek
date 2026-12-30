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

package az.petek.ownership.infrastructure

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.time.Duration

/** What came of a stream in its time: [complete] unless more was still to come when the time was up. */
class BoundedRead(
    val bytes: ByteArray,
    val complete: Boolean,
)

/**
 * The first [maxBytes] of this stream, which is closed afterwards. Whoever sends slower than [within] allows, a byte now
 * and then, is cut off there: a server must not hold a run for as long as it likes. Real time, since the other end is a
 * real one.
 */
suspend fun InputStream.readWithin(
    maxBytes: Int,
    within: Duration,
): BoundedRead =
    withContext(Dispatchers.IO) {
        // Its methods are synchronized: the reader may still be writing when the time is up.
        val arrived = ByteArrayOutputStream()
        val read = CompletableFuture.runAsync({ copyStart(arrived, maxBytes) }, { Thread.ofVirtual().start(it) })
        try {
            read.orTimeout(within.inWholeMilliseconds, TimeUnit.MILLISECONDS).await()
            BoundedRead(arrived.toByteArray(), complete = true)
        } catch (_: TimeoutException) {
            BoundedRead(arrived.toByteArray(), complete = false)
        } finally {
            // Also ends a read that is still waiting.
            close()
        }
    }

private fun InputStream.copyStart(
    into: ByteArrayOutputStream,
    maxBytes: Int,
) {
    val piece = ByteArray(DEFAULT_BUFFER_SIZE)
    var left = maxBytes
    while (left > 0) {
        val count = read(piece, 0, minOf(piece.size, left))
        if (count < 0) return
        into.write(piece, 0, count)
        left -= count
    }
}
