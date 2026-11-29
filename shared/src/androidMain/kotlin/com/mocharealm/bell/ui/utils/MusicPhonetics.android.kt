// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.utils

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mocharealm.accompanist.lyrics.core.utils.PhoneticProvider
import com.mocharealm.accompanist.lyrics.phonetics.AndroidPackLoader
import com.mocharealm.accompanist.lyrics.phonetics.SharedPackLoader

@Composable
internal actual fun rememberMusicPhoneticProvider(languageTag: String): PhoneticProvider {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    return remember(context, languageTag) {
        val korean = android.icu.text.Transliterator.getInstance("Hangul-Latin; Latin-ASCII")
        createMusicPhonetics(
            SharedPackLoader(AndroidPackLoader(context)),
            defaultMusicReadingLocale(languageTag),
        ) { text ->
            synchronized(korean) { korean.transliterate(text).lowercase(java.util.Locale.ROOT) }
        }
    }
}
