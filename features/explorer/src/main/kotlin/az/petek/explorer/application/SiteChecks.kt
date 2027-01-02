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

import az.petek.explorer.domain.TestPattern

/** The names of the site-wide checks (`site_health`, `page_checks`) and what a drafted step says about sharing them. */
internal object SiteChecks {
    const val SESSION = "session"
    const val SLOW = "slow"

    /** `site_health`'s page timing: never fails a step, compared between releases (Faza 14). */
    const val PERF = "perf"

    /** `site_health`'s look of a page on a screen: never fails a step, compared between releases (Faza 14). */
    const val LOOK = "look"

    /** The `site_health` checks that time a page's load, read on the first visit: a look leaves the page cached. */
    val FIRST_VISIT_CHECKS = setOf(SLOW, PERF)

    const val LISTS = "lists"
    const val SHARE = "share"
    const val SHARE_WORK = "work"
    const val DEVICES = "devices"
    const val ALL_DEVICES = "phone,tablet,desktop"

    /** The `site_health` check of each site-wide pattern. */
    val HEALTH_CHECKS: Map<TestPattern, String> =
        mapOf(
            TestPattern.BROKEN_LINKS to "links",
            TestPattern.CONSOLE_ERRORS to "console",
            TestPattern.SLOW_ENDPOINTS to SLOW,
            TestPattern.BACK_BUTTON to "back",
            TestPattern.MOBILE_VIEWPORT to "mobile",
            TestPattern.SESSION_EXPIRY to SESSION,
        )

    const val TOTALS = "totals"
    const val FORMATS = "formats"
    const val ACCESS = "access"
    const val PRIVACY = "privacy"
    const val PLURAL = "plural"
    const val REPEATS = "repeats"
    const val LEAKS = "leaks"

    /** Read with whatever else is read on a page; they need no idea of their own. */
    val READ_ALONG = listOf(LEAKS, TOTALS, FORMATS, ACCESS, PRIVACY, PLURAL, REPEATS, "counts", "order", "objects", "next")

    /** The `page_checks` check of each site-wide pattern (Faza 19). */
    val PAGE_CHECKS: Map<TestPattern, String> =
        mapOf(
            TestPattern.PAGE_ANCHORS to "anchors",
            TestPattern.BROKEN_IMAGES to "images",
            TestPattern.IMAGE_ALT to "alt",
            TestPattern.PAGE_META to "meta",
            TestPattern.OUTBOUND_LINKS to "outbound",
            TestPattern.LANGUAGE_MIRRORS to "mirrors",
            TestPattern.EMPTY_LISTS to LISTS,
        )

    /** The order checks are written in, so a draft reads the same whatever the ideas' order. */
    val CHECK_ORDER =
        listOf(
            "console",
            SLOW,
            PERF,
            LOOK,
            "links",
            "back",
            "mobile",
            SESSION,
            "anchors",
            "images",
            "alt",
            "meta",
            LEAKS,
            TOTALS,
            FORMATS,
            ACCESS,
            PRIVACY,
            PLURAL,
            REPEATS,
            "counts",
            "order",
            "objects",
            "next",
            "outbound",
            "mirrors",
            LISTS,
        )
}
