// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.platform

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.SystemClock
import com.mocharealm.bell.domain.playback.AutoMixHints
import com.mocharealm.bell.domain.repository.DiagnosticCode
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.foundation.audio.AudioEngine
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AndroidDiagnosticReporter(context: Context) : DiagnosticReporter {
    private val appContext = context.applicationContext
    private val directory = File(appContext.filesDir, "diagnostics")
    private val recentTransient = mutableMapOf<DiagnosticCode, Pair<String?, Long>>()
    private val currentLog = File(directory, "application-0.jsonl")
    private val version =
        runCatching {
            appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName
        }
            .getOrNull() ?: "unknown"

    fun initialize() {
        recordPreviousExit()
        installUncaughtExceptionHandler()
        record(DiagnosticCode.ApplicationStarted)
    }

    private fun recordPreviousExit() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching {
            val manager = appContext.getSystemService(ActivityManager::class.java)
            manager.getHistoricalProcessExitReasons(appContext.packageName, 0, 1).firstOrNull()
        }
            .getOrNull()
            ?.let { exit ->
                val code =
                    when (exit.reason) {
                        ApplicationExitInfo.REASON_CRASH -> DiagnosticCode.PreviousExitJvmCrash
                        ApplicationExitInfo.REASON_CRASH_NATIVE ->
                            DiagnosticCode.PreviousExitNativeCrash
                        ApplicationExitInfo.REASON_ANR -> DiagnosticCode.PreviousExitAnr
                        ApplicationExitInfo.REASON_LOW_MEMORY,
                        ApplicationExitInfo.REASON_SIGNALED,
                        ApplicationExitInfo.REASON_FREEZER,
                        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE ->
                            DiagnosticCode.PreviousExitSystemReclaimed
                        ApplicationExitInfo.REASON_USER_REQUESTED,
                        ApplicationExitInfo.REASON_EXIT_SELF -> DiagnosticCode.PreviousExitNormal
                        else -> DiagnosticCode.PreviousExitOther
                    }
                record(code)
            }
    }

    private fun installUncaughtExceptionHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { record(DiagnosticCode.UncaughtJvmException, error.javaClass.name) }
            if (previous != null) previous.uncaughtException(thread, error)
            else
                synchronized(System.err) {
                    System.err.println(
                        "Exception in thread \"${thread.name}\" ${error.javaClass.name}"
                    )
                    error.printStackTrace(System.err)
                }
        }
    }

    override fun record(code: DiagnosticCode, exceptionType: String?) {
        runCatching {
            synchronized(this) {
                val type = exceptionType?.let(::safeType)
                val now = SystemClock.elapsedRealtime()
                if (code in TRANSIENT) {
                    val previous = recentTransient[code]
                    if (previous != null && previous.first == type && now - previous.second < 60_000L)
                        return
                    recentTransient[code] = type to now
                }
                directory.mkdirs()
                val line =
                    "{\"timestamp\":${System.currentTimeMillis()},\"code\":\"${code.id}\",\"exceptionType\":${type?.let { "\"$it\"" } ?: "null"}}\n"
                val bytes = line.toByteArray(Charsets.UTF_8)
                if (currentLog.length() + bytes.size > MAX_LOG_BYTES) rotateLogs()
                FileOutputStream(currentLog, true).use { stream ->
                    stream.write(bytes)
                    // Crash and process lifecycle records stay durable. Routine telemetry
                    // does not need to force a flash barrier on the caller thread.
                    if (code == DiagnosticCode.UncaughtJvmException ||
                        code == DiagnosticCode.ApplicationStarted ||
                        code.id.startsWith("previous_exit_")
                    ) stream.fd.sync()
                }
            }
        }
    }

    override fun lastExitSummary(): String =
        recentLogFiles()
            .asReversed()
            .asSequence()
            .flatMap { it.readLines().asReversed() }
            .mapNotNull(::exitSummary)
            .firstOrNull() ?: "No previous exit information"

    override fun createArchive(): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.writeEntry(
                "manifest.json",
                """{"build":"${safeType(version)}","platform":"Android","lastExit":"${safeType(lastExitSummary())}"}""",
            )
            recentLogFiles().asReversed().forEach { file ->
                if (file.isFile) zip.writeEntry(file.name, file.readBytes())
            }
            zip.writeEntry("audio-engine.txt", safeAudioEngineDiagnostics())
            val mixes = synchronized(recentMixes) { recentMixes.joinToString("\n") }
            if (mixes.isNotEmpty()) zip.writeEntry("automix.txt", mixes)
        }
        return output.toByteArray()
    }

    // Snapshot only on a presented transition. No paths, titles or server identifiers.
    private val recentMixes = ArrayDeque<String>()

    override fun recordPresentedMix(plan: AutoMixHints) {
        val rendered = safeAudioEngineDiagnostics().lineSequence().filter { it.startsWith("mix_") }.joinToString(" ")
        val entry = "plan=${plan.strategy} style=${plan.mixStyle} start_ms=${plan.outgoing.cueMs} " +
            "end_ms=${plan.endMs} entry_ms=${plan.incoming.cueMs} $rendered"
        synchronized(recentMixes) {
            if (recentMixes.size == 16) recentMixes.removeFirst()
            recentMixes.addLast(entry)
        }
    }

    private fun safeAudioEngineDiagnostics(): String {
        val allowed =
            setOf(
                "backend",
                "state",
                "queue_index",
                "position_ms",
                "current_frame",
                "sample_rate",
                "duration_ms",
                "is_paused",
                "playback_generation",
                "rms",
                "clock_read_calls",
                "clock_read_successes",
                "clock_last_position_ms",
                "clock_last_paused",
                "buffered_frames",
                "underruns",
                "last_error",
                "mix_style",
                "mix_span_ms",
                "mix_fallback",
                "mix_stems_unready_frames_total",
            )
        val source =
            runCatching { AudioEngine.getDiagnosticLog() }.getOrNull() ?: return "unavailable\n"
        return source
            .substringBefore("-- buffered music-foundation logs --")
            .lineSequence()
            .mapNotNull { line ->
                val separator = line.indexOf('=')
                if (separator <= 0) return@mapNotNull null
                val key = line.substring(0, separator)
                val value = line.substring(separator + 1)
                if (key !in allowed || value.length > 80 || !value.matches(SAFE_VALUE))
                    return@mapNotNull null
                "$key=$value"
            }
            .joinToString(separator = "\n", postfix = "\n")
            .ifEmpty { "unavailable\n" }
    }

    private fun rotateLogs() {
        File(directory, "application-2.jsonl").delete()
        File(directory, "application-1.jsonl").let { previous ->
            if (previous.exists()) previous.renameTo(File(directory, "application-2.jsonl"))
        }
        currentLog.renameTo(File(directory, "application-1.jsonl"))
    }

    private fun recentLogFiles() =
        (2 downTo 0).map { File(directory, "application-$it.jsonl") }.filter { it.isFile }

    private fun exitSummary(line: String): String? {
        val code = CODE_FIELD.find(line)?.groupValues?.getOrNull(1) ?: return null
        if (!code.startsWith("previous_exit_") && code != DiagnosticCode.PreviousRunAbnormal.id)
            return null
        val time = TIME_FIELD.find(line)?.groupValues?.getOrNull(1) ?: return code
        return "$code@$time"
    }

    private fun safeType(value: String) =
        value.filter { it.isLetterOrDigit() || it in "._$-@" }.take(100).ifEmpty { "unknown" }

    private fun ZipOutputStream.writeEntry(name: String, value: String) =
        writeEntry(name, value.toByteArray(Charsets.UTF_8))

    private fun ZipOutputStream.writeEntry(name: String, value: ByteArray) {
        putNextEntry(ZipEntry(name))
        write(value)
        closeEntry()
    }

    private companion object {
        val TRANSIENT = setOf(
            DiagnosticCode.SyncPlayConnectionFailure,
            DiagnosticCode.SyncPlayMessageFailure,
            DiagnosticCode.SyncPlayCommandFailure,
            DiagnosticCode.AudioEngineBuffering,
            DiagnosticCode.PlaybackCheckpointWriteFailure,
        )
        const val MAX_LOG_BYTES = 512 * 1024L
        val SAFE_VALUE = Regex("[A-Za-z0-9_.+ -]{1,80}")
        val CODE_FIELD = Regex("\\\"code\\\":\\\"([a-z0-9_]+)\\\"")
        val TIME_FIELD = Regex("\\\"timestamp\\\":([0-9]+)")
    }
}
