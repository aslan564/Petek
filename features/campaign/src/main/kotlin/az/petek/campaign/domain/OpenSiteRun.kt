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

/**
 * A run on a site that is not the caller's but is there for anyone to test (ADR-0012, amended 2026-12-29). Everything
 * a run does on the caller's own site it does there too: forms, orders, deletions, races, several testers (the owner's
 * decision). Only the load is bounded, since no such site's owner invites a load test.
 */
object OpenSiteRun {
    /** The most testers live at once: enough for every functional scenario, no more than a small class at work. */
    const val MAX_TESTERS = 10

    /** Whether [campaign] has more testers live at once than [MAX_TESTERS] and has to be resized to that many. */
    fun hasTooManyTesters(campaign: Campaign): Boolean = mostAtOnce(campaign.settings) > MAX_TESTERS

    /** The most testers of [settings] who can be live at once: a wave and whoever stays for all of them: the testers who are alone in their role (`wave_size` does not count them). */
    fun mostAtOnce(settings: CampaignSettings): Int {
        val wave = minOf(settings.waveSize ?: settings.testers, settings.testers)
        val residents =
            settings.roles.counts.values
                .count { it == 1 }
        return minOf(settings.testers, wave + residents)
    }
}
