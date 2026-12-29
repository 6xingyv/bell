// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.desktop.media

import io.github.neoruaa.glasmio.window.WindowsMediaAction
import io.github.neoruaa.glasmio.window.WindowsMediaStatus
import io.github.neoruaa.glasmio.window.prepareWindowsSystemMediaSession
import java.awt.Window

internal fun prepareWindowsMediaSession(owner: Window): DesktopMediaSessionFactory? {
    val host = prepareWindowsSystemMediaSession(owner) ?: return null
    return DesktopMediaSessionFactory { commands ->
        val session = host.open { action, revision, positionMs ->
            val kind = when (action) {
                WindowsMediaAction.Play -> DesktopMediaAction.Play
                WindowsMediaAction.Pause -> DesktopMediaAction.Pause
                WindowsMediaAction.Next -> DesktopMediaAction.Next
                WindowsMediaAction.Previous -> DesktopMediaAction.Previous
                WindowsMediaAction.Seek -> DesktopMediaAction.Seek
                WindowsMediaAction.Stop -> DesktopMediaAction.Stop
            }
            commands(DesktopMediaCommand(kind, revision, positionMs))
        } ?: return@DesktopMediaSessionFactory null
        object : DesktopMediaSessionBackend {
            override fun update(state: DesktopMediaState) = with(state) {
                val status = when (status) {
                    DesktopMediaStatus.Idle -> WindowsMediaStatus.Idle
                    DesktopMediaStatus.Buffering -> WindowsMediaStatus.Buffering
                    DesktopMediaStatus.Playing -> WindowsMediaStatus.Playing
                    DesktopMediaStatus.Paused -> WindowsMediaStatus.Paused
                }
                session.update(revision, status, title, artist, album, positionMs, durationMs, canSeek)
            }

            override fun updateArtwork(revision: Long, bytes: ByteArray?) {
                if (bytes != null) session.updateArtwork(revision, bytes)
            }

            override fun close() = session.close()
        }
    }
}
