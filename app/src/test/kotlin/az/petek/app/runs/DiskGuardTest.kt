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

import az.petek.agent.domain.EvidenceLevel
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

class DiskGuardTest {
    private val gb = 1024L * 1024 * 1024

    @Test
    fun `the need grows with testers, steps, level and repeats`() {
        val failures = DiskGuard.estimate(testers = 30, scenarioSteps = 4, maxDecisions = 20, level = EvidenceLevel.FAILURES)
        failures shouldBe 30L * 4 * 300 * 1024
        DiskGuard.estimate(30, 4, 20, EvidenceLevel.FULL) shouldBe 30L * 4 * 20 * 250 * 1024
        DiskGuard.estimate(30, 4, 20, EvidenceLevel.FAILURES, repeat = 3) shouldBe failures * 3
    }

    @Test
    fun `a run that does not fit stops unless allowed, a tight one is warned about, a roomy one says nothing`() {
        DiskGuard.advise(free = 1 * gb, need = 2 * gb, allowed = false).let {
            it.stop shouldBe true
            it.message!! shouldContain "--over-capacity"
        }
        DiskGuard.advise(free = 1 * gb, need = 2 * gb, allowed = true).stop shouldBe false
        DiskGuard.advise(free = 3 * gb, need = 2 * gb, allowed = false).message!! shouldContain "petek clean"
        DiskGuard.advise(free = 50 * gb, need = 2 * gb, allowed = false).message.shouldBeNull()
    }
}
