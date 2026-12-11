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

package az.petek.browser.domain

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.net.URI

class TargetPathsTest {
    @Test
    fun `a leading slash stays under the target's own path`() {
        val base = URI("http://localhost:5075/myapp/")

        TargetPaths.bind(base, "/Account/Login") shouldBe "/myapp/Account/Login"
        TargetPaths.bind(base, "/myapp/Account/Login") shouldBe "/myapp/Account/Login"
        TargetPaths.bind(base, "/myapp") shouldBe "/myapp"
    }

    @Test
    fun `a target at the host root keeps a leading slash`() {
        val base = URI("http://127.0.0.1:18080")

        TargetPaths.bind(base, "/form") shouldBe "/form"
    }

    @Test
    fun `a web address and a scheme-relative address are left alone`() {
        val base = URI("http://localhost:5075/myapp/")

        TargetPaths.bind(base, "https://staging.example.test/Account/Login") shouldBe
            "https://staging.example.test/Account/Login"
        TargetPaths.bind(base, "//cdn.example.test/app.js") shouldBe "//cdn.example.test/app.js"
    }

    @Test
    fun `a path that is the target's own path with a query or a fragment is not doubled`() {
        val base = URI("http://localhost:5075/myapp/")

        TargetPaths.bind(base, "/myapp?x=1") shouldBe "/myapp?x=1"
        TargetPaths.bind(base, "/myapp#a") shouldBe "/myapp#a"
        TargetPaths.bind(base, "/myapp/?x=1") shouldBe "/myapp/?x=1"
        TargetPaths.bind(base, "/myappendix") shouldBe "/myapp/myappendix"
        TargetPaths.bind(base, "/?x=1") shouldBe "/myapp/?x=1"
    }
}
