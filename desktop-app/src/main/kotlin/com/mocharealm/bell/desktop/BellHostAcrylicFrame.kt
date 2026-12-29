// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import com.mocharealm.bell.domain.repository.ClientPreferencesRepository
import com.mocharealm.bell.ui.composables.BellAppLocale
import com.mocharealm.bell.ui.nav.BellDesktopCaptionInsets
import com.mocharealm.bell.ui.nav.BellDesktopSidebarMaterial
import com.mocharealm.bell.ui.nav.LocalBellDesktopCaptionInsets
import com.mocharealm.bell.ui.nav.LocalBellDesktopSidebarMaterial
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.close
import com.mocharealm.bell.resources.window_maximize
import com.mocharealm.bell.resources.window_minimize
import com.mocharealm.bell.resources.window_restore
import io.github.neoruaa.glasmio.window.WindowMaterial
import io.github.neoruaa.glasmio.window.WindowMaterialStatus
import io.github.neoruaa.glasmio.window.WindowsNativeCaptionStatus
import io.github.neoruaa.glasmio.window.canRequestWindowsHostAcrylic
import io.github.neoruaa.glasmio.window.rememberWindowsMainWindowMaterial
import io.github.neoruaa.glasmio.window.rememberWindowsNativeCaption
import java.util.logging.Logger
import org.jetbrains.compose.resources.stringResource

private val log = Logger.getLogger("com.mocharealm.bell.desktop.hostacrylic")

internal fun desktopHostAcrylicOptIn(): Boolean {
    if (System.getenv("BELL_WINDOWS_HOST_ACRYLIC") != "1" &&
        System.getenv("BELL_WINDOWS_SIDEBAR_MATERIAL") != "1"
    ) return false
    return try {
        canRequestWindowsHostAcrylic()
    } catch (error: RuntimeException) {
        log.fine { "HostAcrylic preflight unavailable: ${error.javaClass.simpleName}" }
        false
    } catch (_: LinkageError) {
        false
    }
}

/** This is installed once in the main Bell Window, never inside its Popup or Dialog content. */
@Composable
internal fun FrameWindowScope.BellHostAcrylicFrame(
    title: String,
    windowState: WindowState,
    preferences: ClientPreferencesRepository,
    onClose: () -> Unit,
    content: @Composable () -> Unit,
) {
    val prefs by preferences.values.collectAsState()
    val dark =
        when (prefs["general.theme"]) {
            "dark" -> true
            "light" -> false
            else -> isSystemInDarkTheme()
        }
    val sidebarMaterialRequested = remember { System.getenv("BELL_WINDOWS_SIDEBAR_MATERIAL") == "1" }
    var sidebarVisible by remember { mutableStateOf(false) }
    val reportSidebarVisible: (Boolean) -> Unit = remember { { sidebarVisible = it } }
    val nativeFrame = remember { System.getenv("BELL_WINDOWS_NATIVE_CAPTION") != "0" }
    val caption = rememberWindowsNativeCaption(dark, enabled = nativeFrame)
    val integratedSidebar = sidebarVisible && caption.status == WindowsNativeCaptionStatus.Ready
    val requested = when {
        sidebarMaterialRequested && integratedSidebar -> WindowMaterial.Mica
        sidebarMaterialRequested -> WindowMaterial.None
        else -> WindowMaterial.HostAcrylic
    }
    val status = rememberWindowsMainWindowMaterial(requested, dark)
    val sidebarMaterialActive = requested == WindowMaterial.Mica &&
        status == WindowMaterialStatus.AppliedCompositorOnly
    LaunchedEffect(caption.status) {
        log.info("Bell main Window native caption: " + caption.status)
    }
    LaunchedEffect(requested, status) {
        if (requested != WindowMaterial.None) {
            log.info("Bell main Window ${requested.name}: $status (compositor attachment only)")
        }
    }
    val fallback = if (dark) Color(0xFF1F2126) else Color(0xFFF4F5F7)
    val background = if (status == WindowMaterialStatus.AppliedCompositorOnly) Color.Transparent else fallback

    val area = caption.safeArea
    val density = LocalDensity.current
    val left = with(density) { (area?.leftPx ?: 0).toDp() }
    val right = with(density) { (area?.rightPx ?: 0).toDp() }
    val top = with(density) { (area?.topPx ?: 0).toDp() }
    val height = maxOf(34.dp, top)

    val chromeHeight = when {
        integratedSidebar -> 0.dp
        caption.status == WindowsNativeCaptionStatus.Fallback -> 42.dp
        else -> height
    }
    val measuredInsets = BellDesktopCaptionInsets(
        topBarLeft = if (integratedSidebar) left else 0.dp,
        topBarRight = if (integratedSidebar) right else 0.dp,
        topBarHeight = maxOf(top, chromeHeight),
        navigationTop = chromeHeight,
    )
    val sidebarMaterial = BellDesktopSidebarMaterial(
        active = sidebarMaterialActive,
        onSidebarVisibleChanged = reportSidebarVisible,
    )

    CompositionLocalProvider(
        LocalBellDesktopCaptionInsets provides measuredInsets,
        LocalBellDesktopSidebarMaterial provides sidebarMaterial,
    ) {
        Box(Modifier.fillMaxSize().background(background)) {
            // The caption is an overlay. Only the navigation scene consumes
            // the standalone caption row; expanded Now Playing remains full-bleed.
            Box(Modifier.fillMaxSize()) { content() }
            if (!integratedSidebar) {
                BellAppLocale(prefs["general.language"] ?: "system") {
                    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                        if (caption.status == WindowsNativeCaptionStatus.Fallback) {
                            Row(
                                Modifier.fillMaxWidth().height(42.dp).padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                WindowDraggableArea(Modifier.weight(1f).fillMaxHeight()) {
                                    BellWindowTitle(title)
                                }
                                TextButton(onClick = { windowState.isMinimized = true }) { Text(stringResource(Res.string.window_minimize)) }
                                val maximized = windowState.placement == WindowPlacement.Maximized
                                TextButton(
                                    onClick = {
                                        windowState.placement =
                                            if (maximized) WindowPlacement.Floating else WindowPlacement.Maximized
                                    },
                                ) {
                                    Text(stringResource(if (maximized) Res.string.window_restore else Res.string.window_maximize))
                                }
                                TextButton(onClick = onClose) { Text(stringResource(Res.string.close)) }
                            }
                        } else {
                            Box(Modifier.fillMaxWidth().height(height).absolutePadding(left = left, right = right)) {
                                BellWindowTitle(title)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BellWindowTitle(title: String) {
    Box(Modifier.fillMaxSize().padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
        Text(
            title,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
