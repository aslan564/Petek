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

package az.petek.evidence.domain

/**
 * The failure keys more than one feature sorts by, told once: the testers' failure reasons, the reports and the scenario
 * writer all take these sets from here, so a new key cannot be a defect of the site in one and the tester's fault in another.
 */
object FailureKeyGroups {
    /** A page itself went wrong; its words are [PageProblems]. */
    const val UNHEALTHY_PAGE = "unhealthy_page"

    /** A check that code made on the site found a defect of it, while the tester did all of its own work. */
    val SITE_CHECKS: Set<String> =
        setOf(
            UNHEALTHY_PAGE,
            "access_not_refused",
            "forbidden_accepted",
            "empty_form_accepted",
            "wrong_email_accepted",
            "search_ignored",
            "wrong_number_accepted",
            "left_unchanged",
            "wrong_login_accepted",
            "rule_broken",
            "unexpected_result",
            "password_mismatch_accepted",
            "filter_ignored",
            "wrong_sorting",
            "edit_lost",
            "saved_twice",
            "record_wrong",
            "basket_wrong",
            "parts_wrong",
            "control_dead",
            "markup_run",
        )

    /** Something around the run was out of reach (the inbox, the AI provider, the site's guard), with what it was. */
    val SURROUNDINGS: Map<String, String> =
        mapOf(
            "mail_unavailable" to "test inbox unreachable",
            "llm_unavailable" to "the AI provider could not be reached",
            "rate_limited" to "the site limited requests from one IP; give each tester its own (PETEK_PROXIES) or exempt the test IP",
            "bot_check" to "the site's guard showed a bot check, which is never answered; let the test IP through on stage",
        )
}
