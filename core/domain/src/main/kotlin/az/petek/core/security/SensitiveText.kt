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

package az.petek.core.security

/**
 * Masks the secrets that links and pages carry by their shape, whoever wrote the text: the values of secret query and
 * fragment parameters (`?token=…`, `&code=…`, `#access_token=…`, also HTML-escaped as `&amp;token=…`), JSON Web Tokens
 * anywhere, and long random path segments of a link (`/verify/9f8e…`). A confirmation or reset link in a step, a
 * finding or a report would otherwise let whoever reads it act as the tester (AGENTS.md rule 10).
 *
 * Only the value goes: `https://portal.example/verify?token=***&lang=az` still says which page was opened. Masking is
 * idempotent, so text that passes twice (written, then read for a report) comes out the same.
 */
object SensitiveText {
    const val MASK = "***"

    /** Parameter names that are secret when they contain one of these (case ignored). */
    private val SECRET_PARTS =
        listOf(
            "token",
            "secret",
            "passw",
            "pwd",
            "signature",
            "jwt",
            "apikey",
            "api_key",
            "api-key",
            "auth",
            "otp",
            "session",
            "credential",
        )

    /** Parameter names that are secret as a whole (case ignored); as parts they would hit ordinary names. */
    private val SECRET_NAMES = setOf("code", "key", "sig", "hash", "nonce", "ticket", "pin", "sid")

    private val PARAMETER = Regex("([?&#;])([A-Za-z0-9_.\\-\\[\\]]{1,64})=([^&#\\s\"'<>)\\]]+)")

    /** The same inside a percent-encoded address (`next=%2F%3Ftoken%3D…%26…`), as sign-in redirects carry it. */
    private val ENCODED_PARAMETER =
        Regex("(%3[Ff]|%26|%23)([A-Za-z0-9_.\\-]{1,64})%3[Dd]((?:(?!%26|%23)[^&#\\s\"'<>)\\]])+)")
    private val JWT = Regex("eyJ[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]{5,}")
    private val LINK = Regex("https?://[^\\s\"'<>?#]+")

    /** A request as evidence tells it, `GET /reset/9f8e…`: its path is not part of a link. */
    private val REQUEST = Regex("\\b(?:GET|POST|PUT|PATCH|DELETE|HEAD) /[^\\s\"'<>?#]+")
    private val PATH_TOKEN = Regex("(?<=/)(?=[A-Za-z0-9_-]*[0-9])(?=[A-Za-z0-9_-]*[A-Za-z])[A-Za-z0-9_-]{32,}(?=/|$)")

    fun scrub(text: String): String {
        if (text.isEmpty()) return text
        val withoutJwt = JWT.replace(text, MASK)
        val withoutParameters =
            PARAMETER.replace(withoutJwt) { match ->
                val (separator, name, value) = match.destructured
                if (isSecretName(name) && value != MASK) "$separator$name=$MASK" else match.value
            }
        val withoutEncoded =
            ENCODED_PARAMETER.replace(withoutParameters) { match ->
                val (separator, name, value) = match.destructured
                if (isSecretName(name) && value != MASK) "$separator$name%3D$MASK" else match.value
            }
        val withoutRequests = REQUEST.replace(withoutEncoded) { PATH_TOKEN.replace(it.value, MASK) }
        return LINK.replace(withoutRequests) { link ->
            val schemeEnd = link.value.indexOf("://") + 3
            val pathStart = link.value.indexOf('/', schemeEnd).takeIf { it >= 0 } ?: return@replace link.value
            link.value.substring(0, pathStart) + PATH_TOKEN.replace(link.value.substring(pathStart), MASK)
        }
    }

    private fun isSecretName(name: String): Boolean {
        val lower = name.lowercase()
        // `author`, `authored` are ordinary; `authorization`, `auth_code`, `oauth_verifier` are not.
        val ordinary = lower.startsWith("author") && !lower.startsWith("authoriz")
        return lower in SECRET_NAMES || (!ordinary && SECRET_PARTS.any { it in lower })
    }
}
