// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Environment
import android.os.ParcelFileDescriptor
import com.mocharealm.bell.data.network.OfflineMediaSource
import com.mocharealm.bell.data.playback.StreamingAudioCache
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.domain.repository.NoopDiagnosticReporter
import io.ktor.client.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

fun androidMediaLibrary(
    context: Context,
    client: HttpClient,
    offlineMediaSource: OfflineMediaSource,
    diagnostics: DiagnosticReporter = NoopDiagnosticReporter,
): FileMediaLibrary {
    val downloadsDirectory = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
    val root = File(downloadsDirectory ?: context.filesDir, "Bell")
    val usesPhoneStorage =
        downloadsDirectory == null || Environment.isExternalStorageEmulated(downloadsDirectory)
    val cache =
        StreamingAudioCache(
            File(context.cacheDir, "audio-stream"),
            client,
            diagnostics = diagnostics,
        )
    val downloads = context.getSystemService(DownloadManager::class.java)
    val network = context.getSystemService(ConnectivityManager::class.java)
    return FileMediaLibrary(
        root,
        cache,
        { session, item, target ->
            withContext(Dispatchers.IO) {
                var found = false
                downloads
                    .query(
                        DownloadManager.Query().setFilterByStatus(DownloadManager.STATUS_SUCCESSFUL)
                    )
                    ?.use { cursor ->
                        while (!found && cursor.moveToNext()) {
                            val uri =
                                runCatching {
                                    android.net.Uri.parse(
                                        cursor.getString(
                                            cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_URI)
                                        )
                                    )
                                }
                                    .getOrNull() ?: continue
                            val server = android.net.Uri.parse(session.server)
                            if (
                                uri.host != server.host ||
                                    uri.port != server.port ||
                                    uri.path?.endsWith("/Audio/${item.id}/stream") != true
                            )
                                continue
                            val id =
                                cursor.getLong(
                                    cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
                                )
                            try {
                                target.parentFile?.mkdirs()
                                val pending = File(target.parentFile, "audio.media.import")
                                ParcelFileDescriptor.AutoCloseInputStream(
                                        downloads.openDownloadedFile(id)
                                    )
                                    .use { input ->
                                        pending.outputStream().use { input.copyTo(it) }
                                    }
                                val expected =
                                    cursor.getLong(
                                        cursor.getColumnIndexOrThrow(
                                            DownloadManager.COLUMN_TOTAL_SIZE_BYTES
                                        )
                                    )
                                check(
                                    pending.length() > 0 &&
                                        (expected <= 0 || pending.length() == expected)
                                )
                                java.nio.file.Files.move(
                                    pending.toPath(),
                                    target.toPath(),
                                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                                )
                                found = true
                            } catch (_: Exception) {}
                        }
                    }
                found
            }
        },
        diagnostics,
        offlineMediaSource,
        phoneStorageLow = if (usesPhoneStorage) ({ context.isPhoneStorageLow() }) else null,
        networkIsCellular = {
            network
                ?.getNetworkCapabilities(network.activeNetwork)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        },
    )
}

@Suppress("DEPRECATION")
private fun Context.isPhoneStorageLow(): Boolean =
    registerReceiver(
        null,
        IntentFilter(Intent.ACTION_DEVICE_STORAGE_LOW),
        Context.RECEIVER_NOT_EXPORTED,
    ) != null
