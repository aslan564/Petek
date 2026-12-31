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

package az.petek.agent.application.runs

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class NewAddressTest {
    @Test
    fun `the form's address takes over the one part that changed, and nothing else`() {
        NewAddress.of("/wiki/Tea/edit", "$HOST/wiki/Green-tea") shouldBe "$HOST/wiki/Green-tea/edit"
        NewAddress.of("/wiki/Tea?action=_edit", "$HOST/wiki/Green-tea?saved=1") shouldBe "$HOST/wiki/Green-tea?action=_edit"
        NewAddress.of("/wiki/Tea/edit", "$HOST/wiki/Tea") shouldBe null
        NewAddress.of("/wiki/Tea/edit", "$HOST/") shouldBe null
        NewAddress.of("/wiki/Tea/edit", "$HOST/pages/Green-tea") shouldBe null
        NewAddress.of("/tea", "$HOST/wiki/Green-tea") shouldBe null
        NewAddress.of("/wiki/Tea press #edit", "$HOST/wiki/Green-tea") shouldBe null
    }

    @Test
    fun `only a link of the same site that edits and deletes nothing is followed`() {
        val here = "$HOST/wiki/Green-tea"
        NewAddress.edits("$HOST/pages/edit?title=Green-tea", here) shouldBe true
        NewAddress.edits("$HOST/wiki/Green-tea?action=_edit", here) shouldBe true
        NewAddress.edits("$HOST/wiki/Green-tea", here) shouldBe false
        NewAddress.edits("$HOST/editors/5", here) shouldBe false
        NewAddress.edits("$HOST/wiki/edit/5/delete", here) shouldBe false
        NewAddress.edits("https://other.test/wiki/Green-tea/edit", here) shouldBe false
    }

    private companion object {
        const val HOST = "https://portal.test"
    }
}
