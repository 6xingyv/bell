// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.platform.DesktopDiagnosticReporter
import com.mocharealm.bell.data.playback.StreamingAudioCache
import com.mocharealm.bell.data.storage.FileMediaLibrary
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.playback.PlaybackCheckpoint
import com.mocharealm.bell.domain.repository.DiagnosticCode
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class DiagnosticReporterTest {
    @Test
    fun `archive includes build exit summary and bounded structured log`() {
        val root = Files.createTempDirectory("bell-diagnostics").toFile()
        try {
            val logger =
                DesktopDiagnosticReporter(root, "1.2.3") {
                    "backend=foundation-audio\nposition_ms=123\nserver=https://private.example\n"
                }
            logger.initialize()
            logger.record(DiagnosticCode.UncaughtJvmException, "example.PlaybackFailure")

            val entries =
                ZipInputStream(ByteArrayInputStream(logger.createArchive())).use { zip ->
                    buildMap {
                        while (true) {
                            val entry = zip.nextEntry ?: break
                            put(entry.name, zip.readBytes().decodeToString())
                        }
                    }
                }

            assertTrue(entries.getValue("manifest.json").contains("1.2.3"))
            assertTrue(entries.getValue("application-0.jsonl").contains("uncaught_jvm_exception"))
            assertTrue(entries.containsKey("audio-engine.txt"))
            assertTrue(entries.getValue("audio-engine.txt").contains("position_ms=123"))
            assertFalse(entries.values.joinToString().contains("https://"))
            assertFalse(entries.values.joinToString().contains("Authorization"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `running marker reports previous abnormal close`() {
        val root = Files.createTempDirectory("bell-diagnostics").toFile()
        try {
            val logger = DesktopDiagnosticReporter(root, "test")
            logger.initialize()
            val marker = root.resolve("running.marker")
            assertTrue(marker.exists())

            DesktopDiagnosticReporter(root, "test").initialize()

            assertTrue(logger.lastExitSummary().contains("previous_run_abnormal"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `legacy playback fields default and corrupt checkpoints are reported`() = runBlocking {
        val root = Files.createTempDirectory("bell-checkpoint").toFile()
        val client = HttpClient(MockEngine { error("not used") })
        val codes = mutableListOf<DiagnosticCode>()
        val reporter =
            object : DiagnosticReporter {
                override fun record(code: DiagnosticCode, exceptionType: String?) {
                    codes += code
                }

                override fun createArchive() = byteArrayOf()

                override fun lastExitSummary() = "test"
            }
        val session = Session("https://music.example", "token", User("user"), "device")
        val media =
            FileMediaLibrary(
                root.resolve("media"),
                StreamingAudioCache(root.resolve("cache"), client),
                diagnostics = reporter,
            )
        try {
            media.savePlayback(
                session,
                PlaybackCheckpoint(listOf(Item("song", "Song")), 0, 15, capturedAt = 1),
            )
            val file = root.resolve("media").walkTopDown().first { it.name == "playback.json" }
            file.writeText(
                Json.encodeToString(PlaybackCheckpoint(listOf(Item("song", "Song")), 0, 15))
            )

            val legacy = media.loadPlayback(session)
            assertTrue(legacy?.queueKeys.isNullOrEmpty())
            assertTrue(legacy?.capturedAt == 0L)

            file.writeText("{")
            assertNull(media.loadPlayback(session))
            assertTrue(DiagnosticCode.PlaybackCheckpointCorrupt in codes)
        } finally {
            media.close()
            client.close()
            root.deleteRecursively()
        }
    }
}
