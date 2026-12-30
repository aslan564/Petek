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

package az.petek.ownership.infrastructure

import az.petek.ownership.domain.OwnershipChallenge
import az.petek.ownership.domain.OwnershipMethod
import az.petek.ownership.domain.OwnershipProbe
import az.petek.ownership.domain.ProofLook
import java.net.URI
import kotlin.time.Duration

/**
 * Looks for the proof file `/.well-known/petek-verification.txt` on the target's own scheme, host and port, read as
 * [SameHostTextFile] reads: a file served by another host proves nothing about this one. Any line equal to
 * [OwnershipChallenge.proofLine] (surrounding spaces ignored) is the proof, so one file can carry the tokens of several
 * machines. A stage with a self-signed certificate uses the DNS record instead.
 */
class HttpProofFile(
    timeout: Duration = SameHostTextFile.DEFAULT_TIMEOUT,
) : OwnershipProbe,
    AutoCloseable {
    private val file = SameHostTextFile(MAX_BYTES, timeout)

    override suspend fun look(
        target: URI,
        challenge: OwnershipChallenge,
    ): ProofLook =
        when (val read = file.read(challenge.fileUrl)) {
            is SameHostTextFile.Read.Failed -> {
                ProofLook.Missing(listOf(read.why))
            }

            is SameHostTextFile.Read.Text -> {
                if (read.hasLine(challenge.proofLine)) {
                    ProofLook.Found(OwnershipMethod.WELL_KNOWN_FILE)
                } else {
                    ProofLook.Missing(listOf("${read.url}: the file has no line ${challenge.proofLine}"))
                }
            }
        }

    override fun close() = file.close()

    private companion object {
        const val MAX_BYTES = 8192
    }
}
