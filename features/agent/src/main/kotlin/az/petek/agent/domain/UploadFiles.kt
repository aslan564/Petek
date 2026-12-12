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

package az.petek.agent.domain

import java.nio.file.Path

/**
 * The files a tester may attach to a site's form (`upload_file`, a flow's `upload` step): the owner's test files in
 * one folder (`PETEK_UPLOADS_DIR`), named relative to it. Nothing outside that folder can be named, so neither the AI
 * nor a campaign file can send the site a file of the machine (a key, a database, another project's data).
 */
interface UploadFiles {
    /** The file [name] names, or why it cannot be attached. */
    fun find(name: String): Lookup

    sealed interface Lookup {
        data class Found(
            val path: Path,
        ) : Lookup

        data class Refused(
            val reason: String,
        ) : Lookup
    }

    companion object {
        /** No upload folder: every file is refused. */
        val NONE: UploadFiles =
            object : UploadFiles {
                override fun find(name: String): Lookup = Lookup.Refused("no folder of test files is set (PETEK_UPLOADS_DIR)")
            }
    }
}
