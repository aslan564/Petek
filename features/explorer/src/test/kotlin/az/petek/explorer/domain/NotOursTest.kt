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

package az.petek.explorer.domain

import az.petek.explorer.support.Models
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

class NotOursTest {
    private val title = Models.field("title")
    private val kept = title.copy(prefilled = true)

    private fun form(
        kind: ActionKind,
        vararg fields: FieldModel,
    ) = Models.form(kind, "go", null, *fields).copy(purpose = "a form")

    @Test
    fun `a text somebody wrote is not written over`() {
        NotOurs.reason(form(ActionKind.UPDATE, kept), "/docs/readme").orEmpty() shouldContain "before the run"
        NotOurs.reason(form(ActionKind.SUBMIT, kept), "/docs/_edit/main/readme.md").orEmpty() shouldContain "before the run"
        // A branch called so is nothing new.
        NotOurs.reason(form(ActionKind.SUBMIT, kept), "/docs/_edit/add-owners/readme.md").orEmpty() shouldContain "before the run"
        NotOurs
            .reason(form(ActionKind.SUBMIT, kept).copy(submitSelector = "role=button[name=\"Commit changes\"]"), "/docs/readme.md")
            .orEmpty() shouldContain "before the run"
    }

    @Test
    fun `a form for something new, an empty one and a number may be sent`() {
        NotOurs.reason(form(ActionKind.CREATE, kept), "/docs/new").shouldBeNull()
        NotOurs.reason(form(ActionKind.UPDATE, title), "/docs/edit").shouldBeNull()
        NotOurs.reason(form(ActionKind.UPDATE, Models.field("limit", "number")), "/limits").shouldBeNull()
    }

    @Test
    fun `a webhook and an integration are not left behind`() {
        val target = Models.field("target", "url")
        NotOurs.reason(form(ActionKind.CREATE, target), "/user/settings/hooks/chat/new").orEmpty() shouldContain "outside address"
        NotOurs.reason(form(ActionKind.CREATE, target.copy(label = "Webhook URL")), "/notify").orEmpty() shouldContain "outside address"
        NotOurs.reason(form(ActionKind.CREATE, target), "/apps/{id}/webhooks").orEmpty() shouldContain "outside address"
        // Somebody's web address, a coat hook in a shop, and a page of integrations without a form of its own.
        NotOurs.reason(form(ActionKind.CREATE, target), "/profile/new").shouldBeNull()
        NotOurs.reason(form(ActionKind.CREATE, title), "/shop/coat-hook").shouldBeNull()
        NotOurs.reason(form(ActionKind.CREATE, Models.field("on", "checkbox")), "/integrations").shouldBeNull()
    }

    @Test
    fun `the settings of the whole site are not saved`() {
        NotOurs.reason(form(ActionKind.UPDATE, title), "/admin/config/settings").orEmpty() shouldContain "whole site"
        NotOurs.reason(form(ActionKind.CREATE, title), "/admin/users").shouldBeNull()
    }

    @Test
    fun `the sign-in data of the account in use stay as they are, a sign-up and an invitation do not touch them`() {
        NotOurs.reason(form(ActionKind.UPDATE, Models.field("username")), "/user/settings").orEmpty() shouldContain "account in use"
        NotOurs.reason(form(ActionKind.SUBMIT, Models.field("new", "password")), "/user/security").orEmpty() shouldContain "account in use"
        NotOurs.reason(form(ActionKind.REGISTER, Models.field("password", "password")), "/account/register").shouldBeNull()
        NotOurs.reason(form(ActionKind.CREATE, Models.field("email", "email")), "/contact").shouldBeNull()
    }

    @Test
    fun `a copy of the site's data sent elsewhere is a connection, whatever kind of copy it is`() {
        val target = Models.field("target", "url")
        listOf("/x/settings/mirrors", "/x/settings/push-mirrors").forEach {
            NotOurs.reason(form(ActionKind.CREATE, target), it).orEmpty() shouldContain "outside address"
        }
    }
}
