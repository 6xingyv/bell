// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.desktop.media

import java.awt.Window
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Level
import java.util.logging.Logger

@Suppress("UNUSED_PARAMETER")
internal fun prepareMacMediaSession(owner: Window): DesktopMediaSessionFactory? {
    if (!System.getProperty("os.name").startsWith("Mac", ignoreCase = true)) return null
    return DesktopMediaSessionFactory { onCommand ->
        if (!MacMediaNative.isAvailable) return@DesktopMediaSessionFactory null
        val listener = MacMediaListener(onCommand)
        val token = MacMediaNative.open(listener)
        if (token == 0L) null else MacDesktopMediaSession(token, listener)
    }
}

private class MacDesktopMediaSession(
    private val token: Long,
    private val listener: MacMediaListener,
) : DesktopMediaSessionBackend {
    override fun update(state: DesktopMediaState) {
        MacMediaNative.update(
            token, state.revision,
            when (state.status) {
                DesktopMediaStatus.Idle -> 0
                DesktopMediaStatus.Buffering -> 1
                DesktopMediaStatus.Playing -> 2
                DesktopMediaStatus.Paused -> 3
            },
            state.positionMs, state.durationMs, state.canSeek,
            state.title, state.artist, state.album,
        )
    }

    override fun updateArtwork(revision: Long, bytes: ByteArray?) {
        MacMediaNative.artwork(token, revision, bytes)
    }

    override fun close() {
        if (listener.active.compareAndSet(true, false)) MacMediaNative.close(token)
    }
}

// Invoked from JNI on the Cocoa thread. The shared onCommand callback enqueues
// a command for the existing player; it must not synchronously wait on Swing.
private class MacMediaListener(private val post: (DesktopMediaCommand) -> Unit) {
    val active = AtomicBoolean(true)

    @Suppress("unused")
    fun onCommand(action: Int, revision: Long, positionMs: Long) {
        if (!active.get()) return
        val kind = when (action) {
            0 -> DesktopMediaAction.Play
            1 -> DesktopMediaAction.Pause
            2 -> DesktopMediaAction.Next
            3 -> DesktopMediaAction.Previous
            4 -> DesktopMediaAction.Seek
            5 -> DesktopMediaAction.Stop
            else -> return
        }
        post(DesktopMediaCommand(kind, revision, positionMs))
    }
}

private object MacMediaNative {
    val isAvailable: Boolean by lazy {
        try {
            val arch = when (System.getProperty("os.arch").lowercase(Locale.ROOT)) {
                "arm64", "aarch64" -> "arm64"
                "amd64", "x86_64" -> "x86_64"
                else -> return@lazy false
            }
            val resource = "/bell-native/macos/$arch/libBellMediaSession.dylib"
            val input = MacMediaNative::class.java.getResourceAsStream(resource) ?: return@lazy false
            val library = Files.createTempFile("bell-media-session-", ".dylib")
            try {
                input.use { Files.copy(it, library, StandardCopyOption.REPLACE_EXISTING) }
                library.toFile().deleteOnExit()
                System.load(library.toAbsolutePath().toString())
                true
            } catch (e: Exception) {
                runCatching { Files.deleteIfExists(library) }
                throw e
            } catch (e: LinkageError) {
                runCatching { Files.deleteIfExists(library) }
                throw e
            }
        } catch (e: Exception) {
            Logger.getLogger("BellMediaSession").log(Level.WARNING, "Could not open macOS media controls", e)
            false
        } catch (e: LinkageError) {
            Logger.getLogger("BellMediaSession").log(Level.WARNING, "Could not load macOS media controls", e)
            false
        }
    }

    external fun open(callback: MacMediaListener): Long
    external fun update(
        token: Long, revision: Long, status: Int, positionMs: Long, durationMs: Long,
        canSeek: Boolean, title: String, artist: String, album: String,
    )
    external fun artwork(token: Long, revision: Long, bytes: ByteArray?)
    external fun close(token: Long)
}
