// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
@Composable
internal actual fun bellUiFontFamily(): androidx.compose.ui.text.font.FontFamily {
    val context = LocalContext.current
    return remember(context) {
        androidx.compose.ui.text.font.FontFamily(
            listOf(200, 300, 400, 500, 600, 700, 800).map { value ->
                val weight = androidx.compose.ui.text.font.FontWeight(value)
                androidx.compose.ui.text.font.Font(
                    path = "sf_pro.ttf",
                    assetManager = context.assets,
                    weight = weight,
                    variationSettings =
                        androidx.compose.ui.text.font.FontVariation.Settings(
                            androidx.compose.ui.text.font.FontVariation.weight(value)
                        ),
                )
            }
        )
    }
}

@Composable
actual fun BellAppLocale(languageTag: String, content: @Composable () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(languageTag) {
        val localeManager =
            context.applicationContext.getSystemService(android.app.LocaleManager::class.java)
        val requestedLocales =
            if (languageTag == "system") android.os.LocaleList.getEmptyLocaleList()
            else android.os.LocaleList.forLanguageTags(languageTag)
        if (localeManager.applicationLocales != requestedLocales) {
            localeManager.applicationLocales = requestedLocales
        }
    }
    content()
}

actual fun isVibrantPlusSupported(): Boolean =
    android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.BAKLAVA

@Composable
actual fun BellBackHandler(enabled: Boolean, back: () -> Unit) {
    androidx.activity.compose.BackHandler(enabled, back)
}

internal actual fun bellFormBottomPadding() = 210.dp
