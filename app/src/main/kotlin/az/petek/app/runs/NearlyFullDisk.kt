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

import java.util.concurrent.atomic.AtomicLong

/**
 * Whether the evidence disk has less than [threshold] free, asked at most once per [everyMillis] (many testers ask after
 * every action). A disk that cannot be read counts as not full: evidence is never dropped on a guess.
 */
class NearlyFullDisk(
    private val freeBytes: () -> Long,
    private val threshold: Long = DiskGuard.NEARLY_FULL,
    private val everyMillis: Long = 30_000,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : () -> Boolean {
    private val checkedAt = AtomicLong(Long.MIN_VALUE)

    @Volatile private var full = false

    override fun invoke(): Boolean {
        val now = nowMillis()
        val last = checkedAt.get()
        if ((last == Long.MIN_VALUE || now - last >= everyMillis) && checkedAt.compareAndSet(last, now)) {
            full = runCatching { freeBytes() < threshold }.getOrDefault(false)
        }
        return full
    }
}
