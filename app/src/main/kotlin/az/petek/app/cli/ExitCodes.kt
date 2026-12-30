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

package az.petek.app.cli

/** Process exit codes of `petek`, stable for scripts and CI. */
object ExitCodes {
    /** Success; for `run`: the run PASSED. */
    const val OK = 0

    /** A check or run found problems (run FAILED, invalid campaign for `plan`, doctor/probe not green). */
    const val FAILURE = 1

    /**
     * Nothing could be done: wrong command line, invalid configuration, refused target, or a run ABORTED for a reason
     * other than [MACHINE_LIMIT].
     */
    const val CONFIG_OR_ABORTED = 2

    /**
     * The run did not pass only because some checks could not be decided (INCONCLUSIVE, Faza 24.12): no step and no check
     * failed. CI can tell a gap of the test from a defect of the site (the owner's decision of 2026-09-30).
     */
    const val INCONCLUSIVE = 3

    /**
     * This machine could not carry the run: too little memory for the testers live at once, or no room on the disk for the
     * evidence. That run tested nothing, and nothing is wrong with its scenario or the site: the same command works on a
     * bigger machine, with fewer testers or with `--over-capacity`. A script can so tell it from a mistake in the campaign
     * ([CONFIG_OR_ABORTED]). When another run of the same command FAILED, the answer is [FAILURE]: a finding is never
     * hidden behind the machine.
     */
    const val MACHINE_LIMIT = 4

    /** Interrupted (Ctrl+C); the run was still torn down and reported. */
    const val INTERRUPTED = 130
}
