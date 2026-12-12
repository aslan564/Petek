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

package az.petek.core.security

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class LocalHostsTest {
    @Test
    fun `loopback and private hosts are local`() {
        LocalHosts.isLocal("localhost") shouldBe true
        LocalHosts.isLocal("app.localhost") shouldBe true
        LocalHosts.isLocal("127.0.0.1") shouldBe true
        LocalHosts.isLocal("10.1.2.3") shouldBe true
        LocalHosts.isLocal("192.168.0.8") shouldBe true
        LocalHosts.isLocal("[::1]") shouldBe true
    }

    @Test
    fun `a public host is not local`() {
        LocalHosts.isLocal("8.8.8.8") shouldBe false
        LocalHosts.isLocal("example.com") shouldBe false
    }
}
