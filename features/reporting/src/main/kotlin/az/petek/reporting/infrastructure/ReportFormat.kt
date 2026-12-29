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

package az.petek.reporting.infrastructure

import az.petek.evidence.domain.CapacityDetail
import az.petek.evidence.domain.EvidenceTier
import az.petek.evidence.domain.FindingClass
import az.petek.evidence.domain.FindingRecord
import az.petek.evidence.domain.KnownIssueState
import az.petek.evidence.domain.NotReached
import az.petek.evidence.domain.RunResult
import az.petek.evidence.domain.StepStatus
import az.petek.reporting.domain.FailureKeys
import az.petek.reporting.domain.ReportModel
import az.petek.reporting.domain.Shelf
import az.petek.reporting.domain.StabilityRow
import az.petek.reporting.domain.StepRow
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

/** Azerbaijani labels and number formats shared by every report format, so Markdown and HTML always agree. */
internal object ReportFormat {
    const val NONE = "—"

    private val timestamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC)

    // A link is only ever a relative path into the run directory: anything with a scheme, an absolute or
    // network path (`/x`, `//host`, `\\host`, which a browser may open as a UNC share) or a control character is dropped.
    private val scheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")
    private val control = Regex("[\\u0000-\\u001f\\u007f]")
    private val imageExtensions = setOf("png", "jpg", "jpeg", "gif", "webp")

    fun title(model: ReportModel): String = "Pətək hesabatı: ${model.run.campaignName}"

    fun findingClass(value: FindingClass): String =
        when (value) {
            FindingClass.BACKEND -> "Backend xətası"
            FindingClass.DELIVERY_UI -> "Çatdırılma / UI xətası"
            FindingClass.SITE_CHECK -> "Sayt yoxlaması"
            FindingClass.INVESTIGATE -> "Araşdırılmalı"
            FindingClass.FLAKY -> "Qeyri-sabit (flaky)"
            FindingClass.AGENT_FAILURE -> "Agent xətası"
            FindingClass.INCONCLUSIVE -> "Sübut yetərli deyil"
        }

    /** How the reports name checks whose evidence could not decide them (Faza 24.12). */
    const val INCONCLUSIVE = "sübutu yetərli olmayan"

    /** How the reports name a difference the scenario's `known_issue` note covers. */
    const val KNOWN = "bilinən fərq"
    const val KNOWN_TITLE = "Bilinən fərqlər"
    const val KNOWN_INTRO =
        "Ssenarinin `known_issue` qeydi olan yoxlamalar. Qeyd qüvvədə olduqca belə yoxlama run-ı keçməmiş saymır; başqa xəta sayır."
    val KNOWN_COLUMNS = listOf("Fərq", "Addım", "Yoxlama", "Vəziyyət", "Testerlər", "Gözlənilən → görünən", "Qeyd bu tarixədək")

    /** Each known difference as a row of [KNOWN_COLUMNS]. */
    fun knownRows(model: ReportModel): List<List<String>> =
        model.knownIssues.map { state ->
            val first = state.records.first()
            listOf(
                "${state.issue.id}: ${state.issue.reason}",
                state.scenarioStep,
                state.type,
                knownOutcome(state.outcome),
                state.records
                    .mapNotNull { it.agentId }
                    .distinct()
                    .size
                    .let { if (it == 0) NONE else "$it" },
                "${first.expected} → ${first.observed ?: NONE}",
                state.issue.until.toString(),
            )
        }

    private fun knownOutcome(outcome: KnownIssueState.Outcome): String =
        when (outcome) {
            KnownIssueState.Outcome.SHOWS -> "hələ var"
            KnownIssueState.Outcome.FIXED -> "düzəlib: ssenaridən qeydi silin"
            KnownIssueState.Outcome.FAILED -> "keçmədi: qeydin vaxtı bitib və ya yoxlama sayta baxa bilməyib"
        }

    /** Said of a run on a site that is not its owner's; [statement] is the page that shows it. */
    fun openTesting(statement: String): String = "Test üçün qurulmuş açıq sayt, sahibliyi təsdiqlənməyib (əsas: $statement)"

    /** The run's result as the report heads it: `keçdi, 1 bilinən fərqlə`. */
    fun runResult(model: ReportModel): String {
        val known = model.shownIssues.size
        val suffix = if (known > 0 && model.run.result == RunResult.PASSED) ", $known ${KNOWN}lə" else ""
        return runResult(model.run.result) + suffix
    }

    /** How the reports head what the run's scenario left unchecked (its `coverage:` lines, 2026-09-30). */
    const val COVERAGE_TITLE = "Bu ssenarinin yoxlamadıqları"

    /** What the explorer noticed while it learned the site for the run: told apart, since nobody checked it again. */
    const val EXPLORER_NOTES_TITLE = "Kəşfiyyatçının gördükləri"
    const val EXPLORER_NOTES_NOTE =
        "Kəşfiyyatçı saytı öyrənərkən bunları qeyd edib. Testerlər onları ayrıca yoxlamayıb, ona görə run-ın nəticəsinə və " +
            "tapıntıların sayına daxil deyil."

    /** Whose the findings are: `saytda 3 · baxılmalı 1 · Pətəkin özünün edə bilmədiyi 2`; null when all are the site's. */
    fun findingsByShelf(findings: List<FindingRecord>): String? {
        val count = findings.groupingBy { Shelf.of(it) }.eachCount()
        if (count.keys.all { it == Shelf.SITE_BUG }) return null
        return listOf(
            "saytda" to count[Shelf.SITE_BUG],
            "insan baxmalıdır" to count[Shelf.INVESTIGATE],
            "Pətəkin özü edə bilmədi" to count[Shelf.TOOL_GAP],
        ).joinToString(" · ") { (name, many) -> "$name: ${many ?: 0}" }
    }

    /** The section of the pages' own timing: every page a tester opened. */
    const val PAGE_SPEED_TITLE = "Səhifə sürəti"
    const val PAGE_SPEED_NOTE =
        "Brauzerin özünün ölçdüyü vaxtlar, səhifə və ekran üzrə testerlərin medianı: ilk bayt, DOM hazır, yüklənmə, əsas " +
            "məzmunun görünməsi (LCP) və yüklənərkən sürüşmə (CLS; 0,10-dan aşağı sabit sayılır). Versiyalar petek compare ilə tutuşdurulur."
    val PAGE_SPEED_COLUMNS = listOf("Səhifə", "Tester", "İlk bayt", "DOM hazır", "Yüklənmə", "LCP", "CLS")

    /** Under it, the changes of screen inside a single-page application. */
    const val SCREENS_TITLE = "Ekran keçidləri (təxmini)"
    const val SCREENS_NOTE =
        "Sayt yeni səhifə yükləmədən ekranı özü dəyişəndə: ünvan dəyişəndən ekranın məzmunu dayanana qədər olan vaxt, " +
            "keçidlər üzrə median. Bu təxminidir və yuxarıdakı yüklənmə vaxtları ilə tutuşdurulmur."
    val SCREENS_COLUMNS = listOf("Ekran", "Tester", "Keçid", "Vaxt")

    /** The header link that downloads the report as a PDF. */
    const val PDF_DOWNLOAD = "PDF yüklə"

    /** The strength of a finding's proof as the owner reads it (Faza 10). */
    fun evidenceTier(value: EvidenceTier): String =
        when (value) {
            EvidenceTier.ORACLE_CONFIRMED -> "Oracle təsdiqlədi"
            EvidenceTier.UI_NETWORK -> "Ekran / şəbəkə sübutu"
            EvidenceTier.LLM_JUDGED -> "Model hökmü (screenshot ilə yoxlayın)"
        }

    fun runResult(value: RunResult): String =
        when (value) {
            RunResult.RUNNING -> "davam edir"
            RunResult.PASSED -> "keçdi"
            RunResult.FAILED -> "keçmədi"
            RunResult.ABORTED -> "dayandırıldı"
        }

    /**
     * The row's result; a refusal the forbidden-action step expected ([FailureKeys.PERMISSION_DENIED]) is not "stuck",
     * and a lost race ([StepRow.lostRace]) is not a failure.
     */
    fun stepStatus(row: StepRow): String =
        if (row.lostRace) {
            "yarışı uduzdu"
        } else if (row.refused || isExpectedRefusal(row)) {
            "icazə verilmədi"
        } else {
            when (StepStatus.entries.firstOrNull { it.name == row.status }) {
                StepStatus.PASSED -> "keçdi"
                StepStatus.FAILED -> "keçmədi"
                StepStatus.SKIPPED -> "ötürüldü"
                StepStatus.BLOCKED -> "ilişdi"
                StepStatus.ERROR -> "xəta"
                null -> row.status.lowercase()
            }
        }

    /** Tone for colouring: `ok`, `bad` or `muted`. */
    fun stepTone(row: StepRow): String =
        when {
            row.lostRace -> "muted"
            row.status == StepStatus.PASSED.name -> "ok"
            row.status == StepStatus.SKIPPED.name || row.refused || isExpectedRefusal(row) -> "muted"
            else -> "bad"
        }

    private fun isExpectedRefusal(row: StepRow): Boolean =
        row.status == StepStatus.BLOCKED.name && FailureKeys.find(row.detail) == FailureKeys.PERMISSION_DENIED

    fun stability(row: StabilityRow): String =
        when {
            row.flaky -> "flaky"
            row.unsteady -> "testerə görə dəyişdi: ${testerCauses(row)} (saytın xətası deyil)"
            row.runs > 0 && row.passed == row.runs -> "sabit"
            else -> "həmişə keçmir"
        }

    /** Why a step did not pass when the site had no part in it (Faza 24.13): `agent`, `mühit`, `yoxlanmadı`. */
    private fun testerCauses(row: StabilityRow): String =
        listOfNotNull(
            "agent".takeIf { row.agentFailures > 0 },
            "mühit".takeIf { row.environmentFailures > 0 },
            "yoxlanmadı".takeIf { row.undecided > 0 },
        ).joinToString(", ")

    fun agent(
        id: String?,
        name: String?,
    ): String =
        when {
            id == null -> "harness"
            name == null || name == id -> id
            else -> "$name ($id)"
        }

    /** The name the report already knows for [agentId] (step rows carry names from the agent directory). */
    fun agentName(
        model: ReportModel,
        agentId: String?,
    ): String? =
        agentId?.let { id ->
            model.steps.firstOrNull { it.agentId == id && it.agentName != null }?.agentName
                ?: model.failedAgents.firstOrNull { it.agentId == id }?.name
        }

    fun instant(value: Instant?): String = value?.let(timestamp::format) ?: NONE

    /** `812 ms`, `12,3 san`, `4 dəq 05 san`, `1 saat 02 dəq`. */
    fun duration(ms: Long): String {
        val seconds = ms / MS_PER_SECOND
        return when {
            ms < MS_PER_SECOND -> "$ms ms"
            ms < MS_PER_MINUTE -> String.format(Locale.ROOT, "%.1f san", ms / MS_PER_SECOND.toDouble()).replace('.', ',')
            ms < MS_PER_HOUR -> String.format(Locale.ROOT, "%d dəq %02d san", seconds / 60, seconds % 60)
            else -> String.format(Locale.ROOT, "%d saat %02d dəq", seconds / 3600, seconds / 60 % 60)
        }
    }

    fun latency(ms: Long?): String = ms?.let { "$it ms" } ?: NONE

    /** A cumulative layout shift as the report writes numbers: two decimals, a decimal comma (`0,02`). */
    fun shift(value: Double?): String = value?.let { String.format(Locale.ROOT, "%.2f", it).replace('.', ',') } ?: NONE

    /** `5 000 000`: grouped so token counts stay readable. */
    fun count(value: Long): String = String.format(Locale.ROOT, "%,d", value).replace(',', ' ')

    fun cost(usd: Double?): String = usd?.let { String.format(Locale.ROOT, "$%.4f", it) } ?: NONE

    fun percent(rate: Double): String = "${(rate * 100).roundToLong()}%"

    fun safeLink(link: String?): String? =
        link?.takeUnless {
            it.isBlank() || scheme.containsMatchIn(it) || it.startsWith('/') || '\\' in it || control.containsMatchIn(it)
        }

    fun isImage(link: String): Boolean = link.substringAfterLast('.', "").lowercase() in imageExtensions

    fun fileLabel(link: String): String = link.substringAfterLast('/')

    /**
     * Writes [content] to a temporary sibling and moves it into place, so a crash or a reader in the middle of a
     * rewrite (`petek report` on an existing run) never sees a half-written report.
     */
    fun writeFile(
        directory: Path,
        fileName: String,
        content: String,
    ): Path {
        Files.createDirectories(directory)
        val target = directory.resolve(fileName)
        val temporary = Files.createTempFile(directory, ".$fileName.", ".tmp")
        try {
            Files.writeString(temporary, content)
            try {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
        return target
    }

    private const val MS_PER_SECOND = 1_000L
    private const val MS_PER_MINUTE = 60_000L
    private const val MS_PER_HOUR = 3_600_000L

    /** The roll call's title, in every format. */
    const val ROLL_CALL_TITLE = "Testerlərin yoxlaması"

    /** The section of testers that finished their work while a check of the site itself failed. */
    const val DB_CHECKS_TITLE = "Baza yoxlamaları"

    const val DB_CHECKS_INTRO = "Kampaniyanın sonunda saytın bazasında (yalnız oxumaqla) aparılan yoxlamalar (`db_checks`)."

    /** A `db_checks` entry's row: the harness's (no agent), named `db_check:<name>`. */
    fun isDbCheck(row: StepRow): Boolean = row.agentId == null && row.scenarioStep.startsWith(DB_CHECK_PREFIX)

    /** A `db_checks` row's own name, without its `db_check:` prefix. */
    fun dbCheckName(row: StepRow): String = row.scenarioStep.removePrefix(DB_CHECK_PREFIX)

    private const val DB_CHECK_PREFIX = "db_check:"

    const val SITE_CHECKS_TITLE = "Saytın keçməyən yoxlamaları"

    const val SITE_CHECKS_INTRO = "Bu sətirlərdə tester işini bitirib; keçməyən saytın özünün yoxlamasıdır."

    const val ALL_FINISHED = "Hər planlanan tester ona verilən bütün addımlara çatdı."

    /** Why a planned tester did not get to a step, by the roll call's key, in the owner's words. */
    fun notReached(key: String): String =
        when (key) {
            NotReached.RUN_ABORTED -> "run dayandırıldı"
            NotReached.WAVE_NOT_STARTED -> "testerin dalğası başlamadı"
            NotReached.FAILED_EARLIER -> "tester əvvəlki addımda düşdü"
            NotReached.NEVER_REACHED -> "run davam etdi, amma tester bu addıma çatmadı (Pətəkin öz boşluğu)"
            else -> key
        }

    /**
     * `Planlanan: 50 tester · İşləyən: 50 · Bütün addımlarını bitirən: 50`; just the testers that acted for a run recorded
     * before rosters were kept.
     */
    fun rollCallLine(model: ReportModel): String {
        val call = model.rollCall
        if (call.planned.isEmpty() && call.acted.isEmpty()) return model.summary.agents.toString()
        return listOfNotNull(
            call.planned.takeIf { it.isNotEmpty() }?.let { "Planlanan: ${it.size} tester" },
            "İşləyən: ${call.acted.size}",
            call.finished?.let { "Bütün addımlarını bitirən: $it" },
        ).joinToString(" · ")
    }

    /** Said instead of a roll call a run never closed: whether anybody was left out is not known. */
    const val ROLL_CALL_MISSING =
        "Bu run-ın testerlərin yoxlaması yazılmayıb (run sona çatmayıb, hələ gedir və ya yoxlamadan əvvəlki run-dır): " +
            "kimin hansı addıma çatmadığı bilinmir."

    /** The over-capacity record as a warning: how many ran at once against the machine's advice. */
    fun overCapacity(detail: String): String {
        val numbers = CapacityDetail.numbers(detail)
        val head =
            if (numbers == null) {
                "Bu maşın üçün tövsiyə olunandan çox tester eyni anda işlədi"
            } else {
                "Eyni anda ${numbers.live} tester işlədi (run-da ${numbers.total}), bu maşın isə ən çox ${numbers.advice} üçün tövsiyə olunur"
            }
        return "$head: gec görünən ekranlar və yavaş səhifələr saytdan yox, maşından ola bilər."
    }

    /** Which other addresses the pages called, and what the owner should do when one of them is the site's API. */
    fun otherOrigins(origins: List<String>): String =
        "Saytın səhifələri başqa ünvanlara da sorğu göndərir: ${origins.joinToString(", ")}. Onlardan biri saytın öz API-sidirsə, " +
            "ünvanını target_profile.api_prefix-də yazın: yazılmayana qədər onun xətaları (429, 500) nəzərə alınmır."
}
