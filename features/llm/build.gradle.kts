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

plugins {
    id("petek.kotlin-jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
    `java-test-fixtures`
}

dependencies {
    api(project(":core:domain"))
    api(libs.kotlinx.serialization.json)
    implementation(libs.anthropic.java)
    implementation(platform(libs.jackson.bom))
    implementation(libs.kotlin.logging)
    // The OpenAI-compatible adapter (one HTTP client for OpenAI, Ollama, Groq, Mistral, OpenRouter, LM Studio...).
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.cio)
    testImplementation(testFixtures(project(":core:domain")))
    // Embedded HTTP server standing in for the Messages API and chat/completions in the HTTP client tests.
    testImplementation(libs.ktor.server.core)
    testImplementation(libs.ktor.server.cio)
}
