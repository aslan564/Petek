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

import az.petek.campaign.domain.FlowFailure
import az.petek.campaign.domain.FlowStep
import az.petek.campaign.domain.JourneyPage
import az.petek.explorer.application.CampaignYamlWriter.quote
import kotlin.time.Duration

/** Steps of the owner's own flows written on one line each, the way `target_profile.flows` is read back. */
internal object FlowYaml {
    fun step(step: FlowStep): String =
        when (step) {
            FlowStep.SaveSession, FlowStep.AccountCreated, FlowStep.Back -> step.key
            else -> "${step.key}: ${arguments(step)}"
        }

    private fun arguments(step: FlowStep): String =
        when (step) {
            FlowStep.SaveSession, FlowStep.AccountCreated, FlowStep.Back -> "true"
            is FlowStep.Goto -> quote(step.path)
            is FlowStep.Check -> quote(step.selector)
            is FlowStep.Click -> quote(step.selector)
            is FlowStep.Hover -> quote(step.selector)
            is FlowStep.Call -> quote(step.name)
            is FlowStep.ClickIfVisible -> quote(step.selector)
            is FlowStep.AssertIdentity -> quote(step.selector)
            is FlowStep.Fill -> map("selector" to quote(step.selector), "value" to quote(step.value))
            is FlowStep.Select -> map("selector" to quote(step.selector), "option" to quote(step.option))
            is FlowStep.Upload -> map("selector" to quote(step.selector), "file" to quote(step.file))
            is FlowStep.Press -> map("selector" to quote(step.selector), "key" to quote(step.chord))
            is FlowStep.Pause -> map("seconds" to seconds(step.duration))
            is FlowStep.EmailCode -> map("selector" to quote(step.selector), "submit" to step.submit?.let(::quote))
            is FlowStep.PhoneCode -> map("selector" to quote(step.selector), "submit" to step.submit?.let(::quote))
            is FlowStep.SetShared -> map("key" to quote(step.sharedKey), "value" to quote(step.value))
            is FlowStep.Read -> read(step)
            is FlowStep.WaitFor -> waitFor(step)
            is FlowStep.ExpectUrl -> expectUrl(step)
            is FlowStep.EmailLink -> emailLink(step)
            is FlowStep.IfVisible -> ifVisible(step)
            is FlowStep.Journey -> journey(step)
        }

    private fun read(step: FlowStep.Read) =
        map("selector" to quote(step.selector), "into" to quote(step.into.toString()), "regex" to step.regex?.let(::quote))

    private fun waitFor(step: FlowStep.WaitFor) =
        map(
            "any" to if (step.text == null) step.selectors.joinToString(", ", "[", "]", transform = ::quote) else null,
            "text" to step.text?.let(::quote),
            "timeout_s" to step.timeout?.let(::seconds),
            "fail" to step.failure?.let(::failure),
        )

    private fun expectUrl(step: FlowStep.ExpectUrl) =
        map("regex" to quote(step.regex), "timeout_s" to step.timeout?.let(::seconds), "fail" to step.failure?.let(::failure))

    private fun emailLink(step: FlowStep.EmailLink) =
        map(
            "purpose" to quote(step.purpose.key),
            "pattern" to step.pattern?.let(::quote),
            "open" to step.open.toString(),
            "into" to step.into?.let { quote(it.toString()) },
        )

    private fun ifVisible(step: FlowStep.IfVisible) =
        map("selector" to quote(step.selector), "then" to steps(step.then), "timeout_s" to step.timeout?.let(::seconds))

    private fun journey(step: FlowStep.Journey) =
        map(
            "label" to quote(step.label),
            "until" to quote(step.until),
            "start" to step.start?.let(::quote),
            "max_visits" to step.maxVisits.toString(),
            "pages" to step.pages.joinToString(", ", "[", "]", transform = ::page),
        )

    private fun page(page: JourneyPage) =
        map(
            "label" to quote(page.label),
            "when" to quote(page.selector),
            "steps" to steps(page.steps),
            "reason" to page.reason.key,
            "stuck" to page.stuck?.let(::failure),
        )

    private fun failure(failure: FlowFailure) =
        map(
            "reason" to failure.reason?.key,
            "message" to failure.message?.let(::quote),
            "error" to failure.error?.let(::quote),
        )

    private fun steps(steps: List<FlowStep>): String =
        steps.joinToString(", ", "[", "]") {
            if (it is FlowStep.SaveSession || it is FlowStep.AccountCreated) step(it) else "{${step(it)}}"
        }

    private fun map(vararg fields: Pair<String, String?>): String =
        fields.filter { it.second != null }.joinToString(", ", "{", "}") { "${it.first}: ${it.second}" }

    private fun seconds(duration: Duration): String = (duration.inWholeMilliseconds / MILLIS).toString()

    private const val MILLIS = 1_000.0
}
