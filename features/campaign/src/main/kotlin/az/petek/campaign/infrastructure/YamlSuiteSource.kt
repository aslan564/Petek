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

package az.petek.campaign.infrastructure

import az.petek.campaign.domain.CampaignValidationException
import az.petek.campaign.domain.LocalCommand
import az.petek.campaign.domain.Suite
import az.petek.campaign.domain.SuiteScenario
import az.petek.campaign.domain.ValidationIssue
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlException
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlScalar
import java.nio.file.Files
import java.nio.file.Path

/**
 * Reads a suite file: `suite.name` and `scenarios`, each a path or `{file, before_run}`. Paths are relative to the
 * suite file. Unknown keys are errors.
 */
class YamlSuiteSource {
    fun load(path: Path): Suite {
        val text =
            try {
                Files.readString(path)
            } catch (e: Exception) {
                fail(null, "cannot read suite file '$path': ${e.message ?: e.javaClass.simpleName}")
            }
        val root =
            try {
                Yaml.default.parseToYamlNode(text) as? YamlMap ?: fail(null, "the suite file must be a map")
            } catch (e: YamlException) {
                fail(e.line, "YAML syntax error: ${e.message}")
            }
        val keys = root.entries.keys.map { it.content }
        keys.filter { it !in ROOT_KEYS }.forEach { fail(null, "unknown key '$it'") }
        val suite =
            root.entries.entries
                .firstOrNull { it.key.content == "suite" }
                ?.value as? YamlMap
                ?: fail(null, "missing required key 'suite'")
        suite.entries.keys
            .map { it.content }
            .filter { it != "name" }
            .forEach { fail(null, "unknown key 'suite.$it'") }
        val name =
            (
                suite.entries.entries
                    .firstOrNull { it.key.content == "name" }
                    ?.value as? YamlScalar
            )?.content?.trim()
                ?: fail(null, "suite.name is required")
        if (name.isEmpty()) fail(null, "suite.name must not be blank")
        val scenariosNode =
            root.entries.entries
                .firstOrNull { it.key.content == "scenarios" }
                ?.value as? YamlList
                ?: fail(null, "scenarios must be a list")
        if (scenariosNode.items.isEmpty()) fail(null, "scenarios must name at least one file")
        val scenarios = scenariosNode.items.mapIndexed { index, item -> scenario(path, index, item) }
        return Suite(name, scenarios)
    }

    private fun scenario(
        suiteFile: Path,
        index: Int,
        item: com.charleskorn.kaml.YamlNode,
    ): SuiteScenario {
        val path = "scenarios[$index]"
        val (fileText, before) =
            when (val node = item) {
                is YamlScalar -> {
                    node.content to emptyList()
                }

                is YamlMap -> {
                    node.entries.keys.map { it.content }.filter { it !in SCENARIO_KEYS }.forEach {
                        fail(null, "unknown key '$path.$it'")
                    }
                    val file =
                        (
                            node.entries.entries
                                .firstOrNull { it.key.content == "file" }
                                ?.value as? YamlScalar
                        )?.content
                            ?: fail(null, "$path.file is required")
                    val beforeNode =
                        node.entries.entries
                            .firstOrNull { it.key.content == "before_run" }
                            ?.value
                    file to commands(beforeNode, "$path.before_run")
                }

                else -> {
                    fail(null, "$path is a file path or {file, before_run}")
                }
            }
        val resolved = suiteFile.parent.resolve(fileText.trim()).normalize()
        if (!Files.isRegularFile(resolved)) fail(null, "$path file '$fileText' does not exist")
        val name =
            resolved.fileName
                .toString()
                .substringBeforeLast('.')
                .ifBlank { resolved.fileName.toString() }
        return SuiteScenario(resolved, name, before)
    }

    private fun commands(
        node: com.charleskorn.kaml.YamlNode?,
        path: String,
    ): List<LocalCommand> {
        if (node == null) return emptyList()
        val list = node as? YamlList ?: fail(null, "$path must be a list")
        return list.items.map { item ->
            val argv =
                when (item) {
                    is YamlScalar -> {
                        listOf(item.content)
                    }

                    is YamlList -> {
                        item.items.map { argument ->
                            (argument as? YamlScalar)?.content ?: fail(null, "$path arguments are single values")
                        }
                    }

                    else -> {
                        fail(null, "$path is a program or a list of arguments")
                    }
                }
            if (argv.isEmpty() || argv.any { it.isBlank() }) fail(null, "$path needs a program")
            LocalCommand(argv)
        }
    }

    private fun fail(
        line: Int?,
        message: String,
    ): Nothing = throw CampaignValidationException(listOf(ValidationIssue(line, message)))

    companion object {
        private val ROOT_KEYS = setOf("suite", "scenarios")
        private val SCENARIO_KEYS = setOf("file", "before_run")

        /** True when the file is a suite (`suite:`), so `petek run` does not read it as a campaign. */
        fun isSuite(path: Path): Boolean =
            try {
                val root = Yaml.default.parseToYamlNode(Files.readString(path)) as? YamlMap ?: return false
                root.entries.keys.any { it.content == "suite" }
            } catch (_: Exception) {
                false
            }
    }
}
