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

package az.petek.app

import az.petek.agent.application.runs.RunFunctions
import az.petek.agent.domain.FailureReason
import az.petek.evidence.domain.FailureKeyGroups
import az.petek.orchestration.application.RunnerSettings
import az.petek.reporting.domain.FailureCause
import az.petek.reporting.domain.FailureKeys
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** Names that two features keep because neither may see the other: this test sees both. */
class KeysStayTogetherTest {
    private val reasons = FailureReason.entries.map { it.key }.toSet()

    @Test
    fun `every failure reason of a tester is a key the reports know`() {
        (reasons - FailureKeys.KNOWN.toSet()).shouldBeEmpty()
    }

    @Test
    fun `every grouped key is a failure reason of a tester, and the reports lay it on the right side`() {
        (FailureKeyGroups.SITE_CHECKS + FailureKeyGroups.SURROUNDINGS.keys - reasons).shouldBeEmpty()
        FailureKeyGroups.SITE_CHECKS.map(FailureKeys::causeOf).distinct() shouldBe listOf(FailureCause.SITE)
        FailureKeyGroups.SURROUNDINGS.keys
            .map(FailureKeys::causeOf)
            .distinct() shouldBe listOf(FailureCause.ENVIRONMENT)
    }

    @Test
    fun `the key of a page that went wrong is the same for the tester, the reports and the triage`() {
        FailureReason.UNHEALTHY_PAGE.key shouldBe FailureKeyGroups.UNHEALTHY_PAGE
        FailureKeys.UNHEALTHY_PAGE shouldBe FailureKeyGroups.UNHEALTHY_PAGE
    }

    @Test
    fun `every run function is a sign-in, a preparation or a check, and a check takes no tester out of a run`() {
        val prepares =
            setOf(RunFunctions.VERIFY_IDENTITY, RunFunctions.READ_EMAIL_CODE, RunFunctions.SEED_COMPANY, RunFunctions.LOGOUT)

        RunnerSettings.DEFAULT_CHECKING_RUN_FUNCTIONS shouldBe
            RunFunctions.NAMES - RunnerSettings.DEFAULT_ACTIVATING_RUN_FUNCTIONS - prepares
    }
}
