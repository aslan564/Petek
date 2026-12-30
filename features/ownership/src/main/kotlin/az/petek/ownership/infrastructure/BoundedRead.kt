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
import java.io.InputStream
import java.net.http.HttpTimeoutException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.time.Duration

/**
 * The first [maxBytes] of this stream, which is closed afterwards. Whoever sends slower than [within] allows, a byte now
 * and then, is given up with an [HttpTimeoutException]: a server must not hold a run for as long as it likes. Real time, since the
 * other end is a real one.
 */
suspend fun InputStream.readWithin(
    maxBytes: Int,
    within: Duration,
): ByteArray =
    withContext(Dispatchers.IO) {
        val read = CompletableFuture.supplyAsync({ readNBytes(maxBytes) }, { Thread.ofVirtual().start(it) })
        try {
            read.orTimeout(within.inWholeMilliseconds, TimeUnit.MILLISECONDS).await()
        } catch (e: TimeoutException) {
            throw HttpTimeoutException("the answer did not end within $within").apply { initCause(e) }
        } finally {
            // Also ends a read that is still waiting.
            close()
        }
    }
