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

import java.nio.file.Files
import java.nio.file.Path

/** One HTML report for a suite: a section per scenario, linking that scenario's own report. */
internal object SuiteReport {
    data class Section(
        val name: String,
        val outcome: String,
        val report: String?,
    )

    fun write(
        evidenceDir: Path,
        suiteName: String,
        sections: List<Section>,
    ): Path {
        val slug =
            suiteName
                .lowercase()
                .replace(UNSAFE, "_")
                .trim('_')
                .take(MAX_SLUG)
                .ifBlank { "suite" }
        val directory = evidenceDir.resolve("suites").resolve(slug)
        Files.createDirectories(directory)
        val file = directory.resolve("index.html")
        val body =
            sections.joinToString("\n") { section ->
                val link =
                    section.report?.let { "<p><a href=\"${escape(it)}\">report</a></p>" } ?: "<p>no report</p>"
                "<section><h2>${escape(section.name)}</h2><p>${escape(section.outcome)}</p>$link</section>"
            }
        Files.writeString(
            file,
            """
            <!DOCTYPE html>
            <html lang="en">
            <head><meta charset="utf-8"><title>${escape(suiteName)}</title></head>
            <body>
            <h1>${escape(suiteName)}</h1>
            $body
            </body>
            </html>
            """.trimIndent(),
        )
        return file
    }

    private fun escape(text: String): String =
        text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")

    private val UNSAFE = Regex("[^a-z0-9_.-]")
    private const val MAX_SLUG = 40
}
