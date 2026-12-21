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

package az.petek.dashboard.infrastructure

import az.petek.core.ids.ArtifactId
import az.petek.core.ids.RunId
import az.petek.dashboard.application.LiveDashboard
import az.petek.dashboard.domain.PanelBackend
import az.petek.dashboard.domain.PanelConflictException
import az.petek.dashboard.domain.PanelNotFoundException
import az.petek.dashboard.domain.PanelRequestException
import az.petek.dashboard.domain.PanelUnavailableException
import az.petek.evidence.domain.ArtifactRecord
import az.petek.evidence.domain.ArtifactStore
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.http.content.LocalPathContent
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path

/**
 * Files the panel serves, never by a path the client chose:
 * - `GET /artifacts/{artifactId}` — a recorded artifact of the run on the board or of the current exploration, found
 *   through the records the dashboard (or the backend) vouches for; immutable, so cached;
 * - `GET /report/...` — the shown run's report directory, and `GET /{owner}/{file}` for the report's relative evidence
 *   links (`../a07/0003-screenshot.png`), answered only with a recorded artifact of that path;
 * - `GET /runs/{runId}/report/...` — the report of any run the backend knows, and `GET /runs/{runId}/{owner}/{file}` for
 *   its evidence links, read from that run's evidence directory with the same checks as the report files;
 * - `GET /report/report.pdf` and `GET /runs/{runId}/report/report.pdf` — the report as a PDF, printed when asked for
 *   ([PanelBackend.reportPdf]) and sent as a download;
 * - `GET /runs/{runId}/report/compare.html` — the run against an earlier run of its scenario (`?baseline=`, by default
 *   the previous one; `?visual=fail` counts a page that looks different as worse): compared when asked for
 *   ([PanelBackend.compare]) and redirected to that pair's own page (`compare-<baseline run>.html`, served like any
 *   report file, its pictures under `visual/`); why not, when the pair cannot be compared.
 */
internal fun Route.fileRoutes(
    dashboard: LiveDashboard,
    artifacts: ArtifactStore,
    backend: PanelBackend,
    reportDirectory: () -> Path?,
) {
    get("/artifacts/{artifactId}") {
        val id = call.parameters["artifactId"]?.takeIf(PLAIN_ID::matches)?.let(::ArtifactId)
        val record = id?.let { dashboard.artifact(it) ?: backend.explorationArtifact(it) }
        if (record == null) return@get call.notFound()
        call.respondArtifact(artifacts, record)
    }
    get("/report") { call.respondRedirect(DashboardJson.REPORT_URL) }
    get("/report/$PDF_FILE") {
        val runId = dashboard.currentRunId
        if (runId == null || reportDirectory() == null) return@get call.notFound("Hesabat hələ hazır deyil.")
        call.respondPdf(backend, runId)
    }
    get("/report/{path...}") {
        val root = reportDirectory()
        if (root == null) return@get call.notFound("Hesabat hələ hazır deyil.")
        call.respondReportFile(root, call.parameters.getAll("path").orEmpty())
    }
    // The report links its evidence relatively (`../a07/0003-screenshot.png`), which resolves to this route.
    get("/{owner}/{file}") {
        val owner = call.parameters["owner"]?.takeIf(OWNER::matches)
        val file = call.parameters["file"]?.takeIf(FILE::matches)
        val record = if (owner == null || file == null) null else dashboard.artifactAt("$owner/$file")
        if (record == null) return@get call.notFound()
        call.respondArtifact(artifacts, record)
    }
    get("/runs/{runId}/report") { call.respondRedirect("/runs/${call.parameters["runId"]?.takeIf(PLAIN_ID::matches) ?: ""}/report/") }
    get("/runs/{runId}/report/$PDF_FILE") {
        val runId = call.historyRun() ?: return@get call.notFound()
        call.respondPdf(backend, runId)
    }
    get("/runs/{runId}/report/$COMPARE_FILE") {
        val runId = call.historyRun() ?: return@get call.notFound()
        val compared =
            try {
                backend.compare(runId, call.request.queryParameters["baseline"]?.trim(), call.request.queryParameters["visual"]?.trim())
            } catch (e: PanelRequestException) {
                return@get call.respondText(e.message.orEmpty(), status = HttpStatusCode.BadRequest)
            } catch (e: PanelConflictException) {
                call.response.header(HttpHeaders.CacheControl, "no-store")
                return@get call.respondText(e.message.orEmpty(), status = HttpStatusCode.Conflict)
            } catch (e: PanelNotFoundException) {
                return@get call.notFound(e.message.orEmpty())
            }
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.respondRedirect(compared.pageUrl)
    }
    get("/runs/{runId}/report/{path...}") {
        val root = call.historyRun()?.let { backend.reportDirectory(it) }
        if (root == null) return@get call.notFound("Bu run üçün hesabat yoxdur.")
        call.respondReportFile(root, call.parameters.getAll("path").orEmpty())
    }
    get("/runs/{runId}/{owner}/{file}") {
        val runId = call.historyRun()?.takeIf { backend.reportDirectory(it) != null }
        val owner = call.parameters["owner"]?.takeIf(OWNER::matches)
        val file = call.parameters["file"]?.takeIf(FILE::matches)
        val path =
            if (runId == null || owner == null || file == null) {
                null
            } else {
                withContext(Dispatchers.IO) { ReportFiles.resolve(artifacts.runDirectory(runId), listOf(owner, file)) }
            }
        if (path == null) return@get call.notFound()
        call.response.header(HttpHeaders.CacheControl, "private, max-age=3600")
        call.response.header(CONTENT_SECURITY_POLICY, ARTIFACT_POLICY)
        call.respond(LocalPathContent(path, ArtifactContent.forFile(path)))
    }
}

private val PLAIN_ID = Regex("[A-Za-z0-9_-]{1,128}")
private val OWNER = Regex("[A-Za-z0-9_-]{1,64}")
private val FILE = Regex("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,127}")
private const val CONTENT_SECURITY_POLICY = "Content-Security-Policy"

/** Captured text and pictures are shown, never run: no script, no plugin, no navigation. */
private const val ARTIFACT_POLICY = "default-src 'none'; style-src 'unsafe-inline'; sandbox"
private const val REPORT_POLICY =
    "default-src 'none'; style-src 'unsafe-inline'; img-src 'self' data:; base-uri 'none'; form-action 'none'; frame-ancestors 'none'"

private fun ApplicationCall.historyRun(): RunId? = parameters["runId"]?.takeIf(PLAIN_ID::matches)?.let(::RunId)

/** The report printed as a PDF beside it (`report/report.pdf`), the name the HTML report links it by. */
private const val PDF_FILE = "report.pdf"

/** Compares the run with an earlier one when asked for, then sends the browser to that pair's own page. */
private const val COMPARE_FILE = "compare.html"

/** [runId]'s report as a PDF download, printed now when needed; why not, when it cannot be printed. */
private suspend fun ApplicationCall.respondPdf(
    backend: PanelBackend,
    runId: RunId,
) {
    val pdf =
        try {
            backend.reportPdf(runId)
        } catch (e: PanelUnavailableException) {
            response.header(HttpHeaders.CacheControl, "no-store")
            return respondText(e.message.orEmpty(), status = HttpStatusCode.ServiceUnavailable)
        } ?: return notFound("Bu run üçün hesabat yoxdur.")
    response.header(HttpHeaders.CacheControl, "no-cache")
    response.header(
        HttpHeaders.ContentDisposition,
        ContentDisposition.Attachment.withParameter(ContentDisposition.Parameters.FileName, "petek-${runId.value}.pdf").toString(),
    )
    respond(LocalPathContent(pdf, ContentType.Application.Pdf))
}

private suspend fun ApplicationCall.respondReportFile(
    root: Path,
    segments: List<String>,
) {
    val file = withContext(Dispatchers.IO) { ReportFiles.resolve(root, segments) } ?: return notFound()
    response.header(HttpHeaders.CacheControl, "no-cache")
    response.header(CONTENT_SECURITY_POLICY, REPORT_POLICY)
    respond(LocalPathContent(file, ReportFiles.contentType(file)))
}

private suspend fun ApplicationCall.respondArtifact(
    artifacts: ArtifactStore,
    record: ArtifactRecord,
) {
    val file =
        withContext(Dispatchers.IO) {
            try {
                artifacts.resolve(record).takeIf { Files.isRegularFile(it) }
            } catch (_: IllegalArgumentException) {
                null
            }
        } ?: return notFound()
    val tag = "\"${record.sha256}\""
    response.header(HttpHeaders.CacheControl, "private, max-age=31536000, immutable")
    response.header(HttpHeaders.ETag, tag)
    response.header(CONTENT_SECURITY_POLICY, ARTIFACT_POLICY)
    if (request.headers[HttpHeaders.IfNoneMatch] == tag) return respond(HttpStatusCode.NotModified)
    respond(LocalPathContent(file, ArtifactContent.type(record.type, file)))
}

internal suspend fun ApplicationCall.notFound(message: String = "Tapılmadı.") {
    response.header(HttpHeaders.CacheControl, "no-store")
    respondText(message, status = HttpStatusCode.NotFound)
}
