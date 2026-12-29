// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.model.SPATIAL_ROOM_STRENGTH_KEY
import com.mocharealm.bell.domain.model.spatialRoomStrengthPercent
import com.mocharealm.bell.domain.model.spatialRoomStrengthRange
import com.mocharealm.bell.domain.playback.AudioOutputController
import com.mocharealm.bell.domain.playback.HeadphoneSpatialStatus
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.settings_spatial_audio
import com.mocharealm.bell.resources.settings_spatial_desktop_unavailable
import com.mocharealm.bell.resources.settings_spatial_desktop_waiting
import com.mocharealm.bell.resources.settings_spatial_desktop_ineligible
import com.mocharealm.bell.resources.settings_spatial_desktop_available
import com.mocharealm.bell.resources.settings_spatial_desktop_armed
import com.mocharealm.bell.resources.settings_spatial_desktop_active
import com.mocharealm.bell.resources.settings_spatial_desktop_description
import com.mocharealm.bell.resources.settings_spatial_audio_description
import com.mocharealm.bell.resources.settings_spatial_head_tracking
import com.mocharealm.bell.resources.settings_spatial_head_tracking_description
import com.mocharealm.bell.resources.settings_spatial_room_strength
import com.mocharealm.bell.resources.settings_spatial_room_strength_description
import com.mocharealm.bell.resources.settings_spatial_room_strength_percent
import com.mocharealm.bell.ui.composables.BellSlider
import com.mocharealm.bell.ui.nav.MusicPage
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

internal const val SpatialAudioEnabledKey = "audio.spatialAudio.enabled"
private const val SpatialHeadTrackingKey = "audio.spatialAudio.headTracking"

internal expect val supportsSpatialAudioPreferences: Boolean
internal expect val supportsSpatialHeadTrackingPreferences: Boolean

@Composable
internal expect fun rememberSpatialAudioPermissionRequest(): () -> Unit

@Composable
internal fun SpatialAudioSettings(
    output: AudioOutputController,
    preferences: Map<String, String>,
    setPreference: (String, String) -> Unit,
    foreground: Color,
    secondary: Color,
    groupColor: Color,
) {
    val title = stringResource(Res.string.settings_spatial_audio)
    val desktop = supportsSpatialAudioPreferences && !supportsSpatialHeadTrackingPreferences
    // Only this visible settings page polls the application output controller.
    // The native render gate is independent of this read-only observation.
    val desktopStatus by produceState<HeadphoneSpatialStatus?>(null, desktop, output) {
        if (desktop) {
            do {
                value = output.headphoneSpatialStatus()
                if (value == HeadphoneSpatialStatus.Unsupported) break
                delay(750)
            } while (true)
        }
    }
    val supported = supportsSpatialAudioPreferences && desktopStatus != HeadphoneSpatialStatus.Unsupported
    val spatialEnabled = supported && preferences[SpatialAudioEnabledKey] == "true"
    val requestRoutePermission = rememberSpatialAudioPermissionRequest()

    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        item(key = "spatial-audio-content") {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                Column {
                    SettingsGroup(groupColor) {
                        SettingsToggleRow(
                            title,
                            spatialEnabled,
                            foreground,
                            secondary,
                            showTopSeparator = false,
                            enabled = supported,
                        ) {
                            setPreference(SpatialAudioEnabledKey, it.toString())
                            if (it) requestRoutePermission()
                        }
                        if (spatialEnabled) {
                            val saved = preferences.spatialRoomStrengthPercent()
                            var percent by remember(saved) { mutableIntStateOf(saved) }
                            SettingsListRow(
                                title = stringResource(Res.string.settings_spatial_room_strength),
                                detail = stringResource(Res.string.settings_spatial_room_strength_percent, percent),
                                showTopSeparator = true,
                            )
                            Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
                                BellSlider(
                                    value = percent.toFloat(),
                                    change = {
                                        percent = it.roundToInt().coerceIn(spatialRoomStrengthRange)
                                    },
                                    range = 0f..100f,
                                    finished = {
                                        if (percent != saved) {
                                            setPreference(SPATIAL_ROOM_STRENGTH_KEY, percent.toString())
                                        }
                                    },
                                )
                            }
                        }
                    }
                    SettingsFooter(
                        stringResource(
                            when {
                                !supported -> Res.string.settings_spatial_desktop_unavailable
                                desktop -> Res.string.settings_spatial_desktop_description
                                else -> Res.string.settings_spatial_audio_description
                            },
                        ),
                    )
                    if (desktop && supported) {
                        SettingsFooter(
                            stringResource(when (desktopStatus) {
                                HeadphoneSpatialStatus.Ineligible -> Res.string.settings_spatial_desktop_ineligible
                                HeadphoneSpatialStatus.Available -> Res.string.settings_spatial_desktop_available
                                HeadphoneSpatialStatus.Armed -> Res.string.settings_spatial_desktop_armed
                                HeadphoneSpatialStatus.Active -> Res.string.settings_spatial_desktop_active
                                else -> Res.string.settings_spatial_desktop_waiting
                            })
                        )
                    }
                    if (spatialEnabled) {
                        SettingsFooter(stringResource(Res.string.settings_spatial_room_strength_description))
                    }
                }
                if (supportsSpatialHeadTrackingPreferences) Column {
                    SettingsGroup(groupColor) {
                        SettingsToggleRow(
                            stringResource(Res.string.settings_spatial_head_tracking),
                            supported && preferences[SpatialHeadTrackingKey] == "true",
                            foreground,
                            secondary,
                            showTopSeparator = false,
                            enabled = spatialEnabled,
                        ) {
                            setPreference(SpatialHeadTrackingKey, it.toString())
                        }
                    }
                    if (supported) {
                        SettingsFooter(stringResource(Res.string.settings_spatial_head_tracking_description))
                    }
                }
            }
        }
    }
}
