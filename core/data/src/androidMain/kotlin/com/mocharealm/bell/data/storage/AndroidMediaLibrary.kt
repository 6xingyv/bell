// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Environment
import com.mocharealm.bell.data.network.OfflineMediaSource
import com.mocharealm.bell.data.playback.StreamingAudioCache
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.domain.repository.NoopDiagnosticReporter
import io.ktor.client.HttpClient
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
    val network = context.getSystemService(ConnectivityManager::class.java)
    return FileMediaLibrary(
        root,
        cache,
        diagnostics,
        offlineMediaSource,
        room = offlineMediaRoom(context, root),
        schedulesMetadataInBackground = true,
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
