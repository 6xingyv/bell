// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import java.io.File
import java.util.Locale
import org.jetbrains.skia.FontMgr

@Composable
internal actual fun bellUiFontFamily(): FontFamily = desktopUiFontFamily

private val desktopUiFontFamily: FontFamily by lazy {
    val path = System.getenv("BELL_UI_FONT_FILE")?.takeIf { it.isNotBlank() }
        ?: return@lazy FontFamily.Default
    val custom = try {
        loadDesktopUiFont(File(path).absoluteFile)
    } catch (_: RuntimeException) {
        null
    }
    custom ?: FontFamily.Default.also {
        System.err.println("Bell: configured UI font is unreadable or invalid; using the default.")
    }
}

@OptIn(ExperimentalTextApi::class)
private fun loadDesktopUiFont(file: File): FontFamily? {
    if (!file.isFile || !file.canRead()) return null
    // Compose's file Font loads lazily. Validate with the same font engine before selecting it.
    val typeface = FontMgr.default.makeFromFile(file.path) ?: return null
    val variableWeight = try {
        if (typeface.glyphsCount == 0) return null
        typeface.variationAxes?.any { it.tag == "wght" } == true
    } finally {
        typeface.close()
    }
    if (!variableWeight) return FontFamily(Font(file = file))
    return FontFamily(
        (200..800 step 100).map { weight ->
            Font(
                file = file,
                weight = FontWeight(weight),
                variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
            )
        }
    )
}

private val systemLocaleAtStartup = Locale.getDefault()

@Composable
actual fun BellAppLocale(languageTag: String, content: @Composable () -> Unit) {
    val localeRevision = remember { mutableIntStateOf(0) }
    LaunchedEffect(languageTag) {
        val requestedLocale =
            if (languageTag == "system") systemLocaleAtStartup
            else Locale.forLanguageTag(languageTag)
        if (Locale.getDefault() != requestedLocale) {
            Locale.setDefault(requestedLocale)
            localeRevision.intValue++
        }
    }
    key(localeRevision.intValue) { content() }
}

actual fun isVibrantPlusSupported(): Boolean = false

@Composable
actual fun BellBackHandler(enabled: Boolean, back: () -> Unit) {
    val state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    NavigationBackHandler(state = state, isBackEnabled = enabled, onBackCompleted = back)
}

internal actual fun bellFormBottomPadding() = 160.dp
