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

package az.petek.campaign.domain

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class TrialValueTest {
    @ParameterizedTest
    @ValueSource(strings = ["   ", " a", "\"quoted\"", "plain", "", "\"", "a = b"])
    fun `a value is read back as it was written`(value: String) {
        TrialValue.read(" ${TrialValue.write(value)} ") shouldBe value
    }

    @Test
    fun `an ordinary value needs no quotes`() {
        TrialValue.write("12.50") shouldBe "12.50"
    }
}
