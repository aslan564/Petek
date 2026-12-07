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

package az.petek.app.diagnostics

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class DoctorAnswerTimeTest {
    @Test
    fun `a quick answer shows its time and nothing more`() {
        Doctor.answerTime(1_240.milliseconds) shouldBe " in 1.2 s"
        Doctor.answerTime(29.seconds) shouldNotContain "decision"
    }

    @Test
    fun `a slow answer says what it costs a run`() {
        val note = Doctor.answerTime(3.minutes)
        note shouldContain " in 180.0 s"
        note shouldContain "every AI decision of a do step waits about this long"
        note shouldContain "an API provider or a local model answers faster"
    }
}
