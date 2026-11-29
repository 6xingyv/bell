// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.repository.LocalStorageUsage
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.app_name
import com.mocharealm.bell.resources.settings_artworks
import com.mocharealm.bell.resources.settings_audio_quality
import com.mocharealm.bell.resources.settings_cache_limit
import com.mocharealm.bell.resources.settings_cache_limit_help
import com.mocharealm.bell.resources.settings_cached_artwork
import com.mocharealm.bell.resources.settings_cached_streaming
import com.mocharealm.bell.resources.settings_cellular_downloading
import com.mocharealm.bell.resources.settings_cellular_streaming
import com.mocharealm.bell.resources.settings_data
import com.mocharealm.bell.resources.settings_download_pins
import com.mocharealm.bell.resources.settings_downloaded_music
import com.mocharealm.bell.resources.settings_downloads
import com.mocharealm.bell.resources.settings_optimize_storage
import com.mocharealm.bell.resources.settings_optimize_storage_help
import com.mocharealm.bell.resources.settings_other
import com.mocharealm.bell.resources.settings_streaming_music
import com.mocharealm.bell.resources.settings_used
import com.mocharealm.bell.resources.settings_wifi_streaming
import com.mocharealm.bell.ui.nav.MusicPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun DataSettings(
    preferences: Map<String, String>,
    setPreference: (String, String) -> Unit,
    sessionAvailable: Boolean,
    mediaRevision: Int,
    sessionRevision: Long,
    loadStorageUsage: suspend () -> LocalStorageUsage,
    supportsCellularDelivery: Boolean,
    supportsDownloadOptimization: Boolean,
    foreground: Color,
    secondary: Color,
    groupColor: Color,
    dark: Boolean,
) {
    val title = stringResource(Res.string.settings_data)
    val bell = stringResource(Res.string.app_name)
    val downloadedMusic = stringResource(Res.string.settings_downloaded_music)
    val cachedStreaming = stringResource(Res.string.settings_cached_streaming)
    val cachedArtwork = stringResource(Res.string.settings_cached_artwork)
    val other = stringResource(Res.string.settings_other)
    val audioQuality = stringResource(Res.string.settings_audio_quality)
    val cellular = stringResource(Res.string.settings_cellular_streaming)
    val wifi = stringResource(Res.string.settings_wifi_streaming)
    val downloads = stringResource(Res.string.settings_downloads)
    val qualityOptions = settingsPreferenceDefinition("data.wifiQuality")!!.options
    val cacheLimit = stringResource(Res.string.settings_cache_limit)
    val artworks = stringResource(Res.string.settings_artworks)
    val streaming = stringResource(Res.string.settings_streaming_music)
    val cellularDownloading = stringResource(Res.string.settings_cellular_downloading)
    val downloadPins = stringResource(Res.string.settings_download_pins)
    val optimize = stringResource(Res.string.settings_optimize_storage)
    val optimizeHelp = stringResource(Res.string.settings_optimize_storage_help)
    val cacheHelp = stringResource(Res.string.settings_cache_limit_help)
    val usage by
        produceState(LocalStorageUsage(), sessionAvailable, mediaRevision, sessionRevision) {
            if (!sessionAvailable) return@produceState
            value = withContext(Dispatchers.IO) { loadStorageUsage() }
        }
    val totalBytes =
        usage.downloadedBytes +
            usage.streamingCacheBytes +
            usage.artworkCacheBytes +
            usage.otherBytes
    val used =
        stringResource(Res.string.settings_used, formatStorageBytes(totalBytes, decimalPlaces = 2))

    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        item(key = "data-settings-content") {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                SettingsGroup(groupColor) {
                    StorageUsageCard(
                        bell = bell,
                        total = used,
                        usage = usage,
                        downloadedMusic = downloadedMusic,
                        cachedStreaming = cachedStreaming,
                        cachedArtwork = cachedArtwork,
                        other = other,
                    )
                }
                SettingsSection(audioQuality, secondary) {
                    SettingsGroup(groupColor) {
                        SettingsChoiceRow(
                            title = cellular,
                            value = preferences["data.cellularQuality"] ?: "high",
                            options = qualityOptions,
                            foreground = foreground,
                            secondary = secondary,
                            preferenceKey = "data.cellularQuality",
                            enabled = supportsCellularDelivery,
                            showTopSeparator = false,
                        )
                        SettingsDivider(dark)
                        SettingsChoiceRow(
                            title = wifi,
                            value = preferences["data.wifiQuality"] ?: "original",
                            options = qualityOptions,
                            foreground = foreground,
                            secondary = secondary,
                            preferenceKey = "data.wifiQuality",
                        )
                        SettingsDivider(dark)
                        SettingsChoiceRow(
                            title = downloads,
                            value = preferences["data.downloadQuality"] ?: "original",
                            options = qualityOptions,
                            foreground = foreground,
                            secondary = secondary,
                            preferenceKey = "data.downloadQuality",
                        )
                    }
                }
                SettingsSection(cacheLimit, secondary) {
                    SettingsGroup(groupColor) {
                        SettingsChoiceRow(
                            title = artworks,
                            value = preferences["data.artworkCache"] ?: "1 GB",
                            options = listOf("256 MB", "512 MB", "1 GB", "2 GB").map { it to it },
                            foreground = foreground,
                            secondary = secondary,
                            preferenceKey = "data.artworkCache",
                            showTopSeparator = false,
                        )
                        SettingsDivider(dark)
                        SettingsChoiceRow(
                            title = streaming,
                            value = preferences["data.streamingCache"] ?: "3 GB",
                            options =
                                listOf("512 MB", "1 GB", "2 GB", "3 GB", "5 GB").map { it to it },
                            foreground = foreground,
                            secondary = secondary,
                            preferenceKey = "data.streamingCache",
                        )
                    }
                    SettingsFooter(cacheHelp)
                }
                SettingsSection(downloads, secondary) {
                    SettingsGroup(groupColor) {
                        SettingsListRow(
                            title = downloadedMusic,
                            detail = formatStorageBytes(usage.downloadedBytes),
                            showTopSeparator = false,
                        )
                        SettingsDivider(dark)
                        SettingsToggleRow(
                            cellularDownloading,
                            preferences["data.cellularDownloading"] != "false",
                            foreground,
                            secondary,
                            enabled = supportsCellularDelivery,
                        ) {
                            setPreference("data.cellularDownloading", it.toString())
                        }
                        SettingsDivider(dark)
                        SettingsToggleRow(
                            downloadPins,
                            preferences["data.downloadPins"] == "true",
                            foreground,
                            secondary,
                        ) {
                            setPreference("data.downloadPins", it.toString())
                        }
                        SettingsDivider(dark)
                        SettingsToggleRow(
                            optimize,
                            preferences["data.optimizeStorage"] == "true",
                            foreground,
                            secondary,
                            enabled = supportsDownloadOptimization,
                        ) {
                            setPreference("data.optimizeStorage", it.toString())
                        }
                    }
                    SettingsFooter(optimizeHelp)
                }
            }
        }
    }
}
