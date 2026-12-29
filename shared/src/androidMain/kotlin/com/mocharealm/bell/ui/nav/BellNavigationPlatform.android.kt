// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.view.WindowInsets as PlatformInsets
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.captionBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.search_music
import com.mocharealm.bell.resources.voice_input_unavailable
import org.jetbrains.compose.resources.stringResource

@Composable
internal actual fun bellUsesTabletNavigation(): Boolean {
    val window = LocalWindowInfo.current.containerDpSize
    return if (window.width > 0.dp && window.height > 0.dp)
        minOf(window.width, window.height) >= 600.dp
    else LocalConfiguration.current.smallestScreenWidthDp >= 600
}

@Composable
internal actual fun bellPlayerCaptionClearance(): Dp {
    val density = LocalDensity.current
    val captionTop = WindowInsets.captionBar.getTop(density)
    if (captionTop <= 0) return 0.dp
    val viewport = LocalWindowInfo.current.containerSize
    val insets = LocalView.current.rootWindowInsets
    // The now-playing controls span the pane, so keep them below the true
    // occupied caption band. The art/backdrop still paints across that band.
    val occupiedBottom =
        if (Build.VERSION.SDK_INT >= 35 && viewport.width > 0 && viewport.height > 0)
            insets?.getBoundingRects(PlatformInsets.Type.captionBar()).orEmpty()
                .filter { it.left < viewport.width && it.right > 0 && it.top < captionTop && it.bottom > 0 }
                .maxOfOrNull { it.bottom.coerceAtMost(viewport.height) } ?: 0
        else 0
    return with(density) { maxOf(captionTop, occupiedBottom).toDp() }
}

private data class TaskNavigationAccount(val protocol: ServerProtocol, val host: String, val userId: String)

/** One instance in this Activity's store, never in the process playback graph. */
private class BellAndroidTaskNavigation : ViewModel() {
    private var account: TaskNavigationAccount? = null
    private var navigator: NavigationViewModel? = null

    fun navigation(initialRoute: String, session: Session?): NavigationViewModel {
        val key = session?.let { TaskNavigationAccount(it.protocol, it.storageServer, it.user.id) }
        if (key != account) {
            account = key
            navigator = null
        }
        return navigator ?: NavigationViewModel(initialRoute).also { navigator = it }
    }
}

@Composable
internal actual fun rememberBellTaskNavigation(initialRoute: String, session: Session?): NavigationViewModel {
    val owner = LocalView.current.findViewTreeViewModelStoreOwner()
    val task = remember(owner) {
        owner?.let {
            ViewModelProvider(it, viewModelFactory { initializer { BellAndroidTaskNavigation() } })[
                BellAndroidTaskNavigation::class.java
            ]
        }
    }
    val identity = session?.let { TaskNavigationAccount(it.protocol, it.storageServer, it.user.id) }
    return remember(task, identity) { task?.navigation(initialRoute, session) ?: NavigationViewModel(initialRoute) }
}

internal actual fun bellStartsWithExpandedSidebar(): Boolean = false

@Composable
internal actual fun rememberBellVoiceSearch(onResult: (String) -> Unit): (() -> Unit)? {
    val callback by rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK)
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(callback)
    }
    val context = LocalContext.current
    val prompt = stringResource(Res.string.search_music)
    val unavailable = stringResource(Res.string.voice_input_unavailable)
    return {
        try {
            launcher.launch(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
            )
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, unavailable, Toast.LENGTH_SHORT).show()
        }
    }
}
