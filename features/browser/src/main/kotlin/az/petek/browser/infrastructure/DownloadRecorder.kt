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

package az.petek.browser.infrastructure

import az.petek.browser.domain.DownloadedFile
import az.petek.core.time.HarnessTimestamp
import com.microsoft.playwright.BrowserContext
import com.microsoft.playwright.Download
import com.microsoft.playwright.PlaywrightException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit
import kotlin.time.TimeSource

/**
 * The files one session's pages gave the browser. A download is only noted while Playwright reports it and read when asked
 * for: reading waits for the whole file, which a handler must not. Session thread only, like every Playwright object.
 *
 * Playwright's own wait for a file has no limit, and a site may start one it never finishes: such a file is given up after
 * the patience of the call that reads it ([Alarm]) and stays "not completed" from then on.
 */
internal class DownloadRecorder {
    private class Entry(
        val download: Download,
        val at: HarnessTimestamp,
    ) {
        var file: DownloadedFile? = null
    }

    private val entries = ArrayDeque<Entry>()

    fun started(
        download: Download,
        at: HarnessTimestamp,
    ) {
        if (entries.any { it.download === download }) return
        if (entries.size == CAPACITY) entries.removeFirst()
        entries += Entry(download, at)
    }

    /** The files of [since] and later; all of them together are waited for no longer than about [patience]. */
    fun since(
        since: HarnessTimestamp,
        patience: Duration,
        named: Regex? = null,
    ): List<DownloadedFile> {
        val began = TimeSource.Monotonic.markNow()
        return entries
            .toList()
            .filter { it.at.monotonicNanos >= since.monotonicNanos }
            // One that never ends must not hide the finished one after it, so each gets a moment of its own.
            .map { entry ->
                val name = nameOf(entry.download)
                if (entry.file == null && named?.containsMatchIn(name) == false) {
                    DownloadedFile(name, 0, null, entry.at, DownloadedFile.ANOTHER_NAME)
                } else {
                    read(entry, (patience - began.elapsedNow()).coerceAtLeast(LEAST_PATIENCE))
                }
            }
    }

    /** What [download] brought, waiting for it to end; [now] is when it started if nobody had noted it. */
    fun read(
        download: Download,
        now: HarnessTimestamp,
    ): DownloadedFile {
        started(download, now)
        return read(entries.first { it.download === download }, DownloadedFile.LONGEST_WAIT)
    }

    private fun read(
        entry: Entry,
        patience: Duration,
    ): DownloadedFile = entry.file ?: measure(entry, patience).also { entry.file = it }

    /** The file goes through a temporary copy, since a browser reached over a connection has it on its own side. */
    private fun measure(
        entry: Entry,
        patience: Duration,
    ): DownloadedFile {
        val name = nameOf(entry.download)
        val copy = Files.createTempFile("petek-", ".download")
        var givenUp = false
        return try {
            Alarm.during(entry.download.page().context(), patience, ring = {
                givenUp = true
                entry.download.cancel()
            }) { entry.download.saveAs(copy) }
            DownloadedFile(name, Files.size(copy), typeOf(name), entry.at)
        } catch (e: PlaywrightException) {
            val reason = e.message.orEmpty()
            // The browser is gone: that says nothing about the file, and the session may be opened again.
            if (!givenUp && PlaywrightFailures.isLostContext(reason)) throw e
            val failure =
                if (givenUp) {
                    "still coming after ${patience.toDouble(
                        DurationUnit.SECONDS,
                    ).roundToInt()} s"
                } else {
                    PlaywrightFailures.reasonOf(reason)
                }
            DownloadedFile(name, 0, typeOf(name), entry.at, failure)
        } finally {
            Files.deleteIfExists(copy)
        }
    }

    private fun nameOf(download: Download): String = shortened(download.suggestedFilename().ifBlank { "download" })

    /** The site chooses the name; a file system would not take a longer one, and a pattern could go over it for ever. */
    private fun shortened(name: String): String =
        if (name.length <= MAX_NAME) name else name.take(MAX_NAME - EXTENSION) + name.takeLast(EXTENSION)

    /** Guessed from the file name; an unknown one is left out rather than made up. */
    private fun typeOf(name: String): String? =
        runCatching { Files.probeContentType(Path.of(name.substringAfterLast('/').substringAfterLast('\\'))) }.getOrNull()

    private companion object {
        const val CAPACITY = 100
        const val MAX_NAME = 200
        const val EXTENSION = 16
        val LEAST_PATIENCE = 1.seconds
    }
}

/**
 * Ends a Playwright call that has no limit of its own. Such a call holds the session's thread, but handles the browser's
 * events meanwhile, so a page of its own (in a context of its own, which no site sees) sends one when the time is up.
 */
internal object Alarm {
    fun <T> during(
        context: BrowserContext,
        limit: Duration,
        ring: () -> Unit,
        call: () -> T,
    ): T =
        // A context always has its browser here; only one opened with a profile folder of its own has none.
        checkNotNull(context.browser()).newContext().use { own ->
            val page = own.newPage()
            page.onConsoleMessage { ring() }
            page.evaluate("ms => { setTimeout(() => console.log('time is up'), ms) }", limit.inWholeMilliseconds.toDouble())
            call()
        }
}
