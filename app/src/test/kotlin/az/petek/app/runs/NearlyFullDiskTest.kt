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

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class NearlyFullDiskTest {
    @Test
    fun `the free space is read at most once per interval and an unreadable disk is not full`() {
        var free = 5L
        var reads = 0
        var now = 0L
        val disk =
            NearlyFullDisk({
                reads++
                free
            }, threshold = 10, everyMillis = 1000, nowMillis = { now })

        disk() shouldBe true
        free = 50
        now = 500
        disk() shouldBe true
        reads shouldBe 1
        now = 1500
        disk() shouldBe false
        reads shouldBe 2

        NearlyFullDisk({ error("no disk") }, threshold = 10)() shouldBe false
    }
}
