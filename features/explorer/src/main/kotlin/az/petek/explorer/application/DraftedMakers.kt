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

package az.petek.explorer.application

import az.petek.explorer.domain.AskedArea
import az.petek.explorer.domain.Maker
import az.petek.explorer.domain.Makers
import az.petek.explorer.domain.SiteModel

/** The buttons a draft builds something of its own with ([Makers]); [name] is how a person is told of one. */
internal class DraftedMakers(
    private val model: SiteModel,
    private val area: AskedArea,
    private val name: (Maker) -> String,
) {
    /** Those that are named by a [literal] selector, as many as a draft takes; the others go to [leaveOut] with the reason. */
    fun chosen(
        literal: (String) -> Boolean,
        leaveOut: (reason: String, what: String) -> Unit,
    ): List<Maker> {
        Makers.leftAlone(model, area).forEach { (maker, reason) -> leaveOut("nothing is built with it: $reason", name(maker)) }
        val (makers, unnamed) = Makers.of(model, area).partition { literal(it.action.selector) }
        unnamed.forEach { leaveOut("its button cannot be named in a step", name(it)) }
        makers.drop(MAX_MAKERS).forEach { leaveOut("a draft builds with $MAX_MAKERS buttons at most", name(it)) }
        return makers.take(MAX_MAKERS)
    }

    private companion object {
        const val MAX_MAKERS = 2
    }
}
