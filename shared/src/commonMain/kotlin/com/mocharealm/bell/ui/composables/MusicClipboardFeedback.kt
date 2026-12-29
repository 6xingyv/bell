// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.clipboard_copy_failed
import com.mocharealm.bell.resources.clipboard_copy_succeeded
import com.mocharealm.bell.resources.system_share_unavailable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

internal class MusicClipboardFeedback(
    private val scope: CoroutineScope,
    private val copyText: suspend (String) -> Boolean,
) {
    private class Result(val copied: Boolean?, val unavailableText: String? = null)
    private var result by mutableStateOf<Result?>(null)
    private var copying: Result? = null

    fun report(copied: Boolean) {
        result = Result(copied)
    }

    fun shareUnavailable(text: String) {
        result = Result(null, text)
    }

    val copyAvailable: Boolean get() = result?.unavailableText != null

    fun copyPending() {
        val pending = result ?: return
        val text = pending.unavailableText ?: return
        if (copying === pending) return
        copying = pending
        scope.launch {
            try {
                val copied = copyText(text)
                if (result === pending) report(copied)
            } finally {
                if (copying === pending) copying = null
            }
        }
    }

    @Composable
    fun message(): String? {
        val current = result ?: return null
        LaunchedEffect(current) {
            delay(if (current.unavailableText == null) 2500 else 12000)
            if (result === current) result = null
        }
        return stringResource(
            when (current.copied) {
                true -> Res.string.clipboard_copy_succeeded
                false -> Res.string.clipboard_copy_failed
                null -> Res.string.system_share_unavailable
            },
        )
    }
}

@Composable
internal fun rememberMusicClipboardFeedback(visible: Boolean = true, scopeKey: Any? = null): MusicClipboardFeedback {
    val scope = rememberCoroutineScope()
    val copyText = rememberMusicShareCopy()
    return remember(visible, scopeKey, scope, copyText) { MusicClipboardFeedback(scope, copyText) }
}
