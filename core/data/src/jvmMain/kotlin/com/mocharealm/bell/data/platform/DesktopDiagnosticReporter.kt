// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.platform

import com.mocharealm.bell.domain.repository.DiagnosticCode
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DesktopDiagnosticReporter(
    private val directory: File,
    private val buildId: String,
    private val engineDiagnostics: () -> String = { "unavailable\n" },
) : DiagnosticReporter {
    private val marker = File(directory, "running.marker")
    private val currentLog = File(directory, "application-0.jsonl")

    fun initialize() {
        runCatching {
            directory.mkdirs()
            if (marker.exists()) record(DiagnosticCode.PreviousRunAbnormal)
            marker.writeText("running\n")
        }
        installUncaughtExceptionHandler()
        record(DiagnosticCode.ApplicationStarted)
    }

    fun markNormalExit() {
        record(DiagnosticCode.PreviousExitNormal)
        runCatching { marker.delete() }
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
                directory.mkdirs()
                val type = exceptionType?.let(::safeType)
                val line =
                    "{\"timestamp\":${System.currentTimeMillis()},\"code\":\"${code.id}\",\"exceptionType\":${type?.let { "\"$it\"" } ?: "null"}}\n"
                val bytes = line.toByteArray(Charsets.UTF_8)
                if (currentLog.length() + bytes.size > MAX_LOG_BYTES) rotateLogs()
                FileOutputStream(currentLog, true).use { stream ->
                    stream.write(bytes)
                    stream.fd.sync()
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
        directory.mkdirs()
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.writeEntry(
                "manifest.json",
                """{"build":"${safeType(buildId)}","platform":"Desktop","lastExit":"${safeType(lastExitSummary())}"}""",
            )
            recentLogFiles().asReversed().forEach { file ->
                if (file.isFile) zip.writeEntry(file.name, file.readBytes())
            }
            zip.writeEntry("audio-engine.txt", safeAudioEngineDiagnostics())
        }
        return output.toByteArray()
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

    private fun safeAudioEngineDiagnostics(): String {
        val allowed =
            setOf(
                "backend",
                "state",
                "app_volume_supported",
                "stem_separator",
                "stem_inference_lanes",
                "stem_lane_0",
                "stem_lane_1",
                "queue_index",
                "position_ms",
                "duration_ms",
                "is_paused",
                "speed",
                "playback_generation",
            )
        return runCatching { engineDiagnostics() }
            .getOrNull()
            ?.lineSequence()
            ?.mapNotNull { line ->
                val separator = line.indexOf('=')
                if (separator <= 0) return@mapNotNull null
                val key = line.substring(0, separator)
                val value = line.substring(separator + 1)
                if (key !in allowed || value.length > 80 || !value.matches(SAFE_VALUE))
                    return@mapNotNull null
                "$key=$value"
            }
            ?.joinToString(separator = "\n", postfix = "\n")
            ?.ifEmpty { "unavailable\n" } ?: "unavailable\n"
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
        const val MAX_LOG_BYTES = 512 * 1024L
        val SAFE_VALUE = Regex("[A-Za-z0-9_.+ -]{1,80}")
        val CODE_FIELD = Regex("\\\"code\\\":\\\"([a-z0-9_]+)\\\"")
        val TIME_FIELD = Regex("\\\"timestamp\\\":([0-9]+)")
    }
}
