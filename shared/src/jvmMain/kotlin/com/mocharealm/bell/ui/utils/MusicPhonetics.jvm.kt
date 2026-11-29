// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.utils

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mocharealm.accompanist.lyrics.core.utils.PhoneticProvider
import com.mocharealm.accompanist.lyrics.phonetics.ClasspathPackLoader
import com.mocharealm.accompanist.lyrics.phonetics.SharedPackLoader

@Composable
internal actual fun rememberMusicPhoneticProvider(languageTag: String): PhoneticProvider {
    return remember(languageTag) {
        val korean = com.ibm.icu.text.Transliterator.getInstance("Hangul-Latin; Latin-ASCII")
        createMusicPhonetics(
            SharedPackLoader(ClasspathPackLoader()),
            defaultMusicReadingLocale(languageTag),
        ) { text ->
            synchronized(korean) { korean.transliterate(text).lowercase(java.util.Locale.ROOT) }
        }
    }
}
