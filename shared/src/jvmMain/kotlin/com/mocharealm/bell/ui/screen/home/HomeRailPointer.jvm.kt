// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.home
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.awt.LocalAwtWindow
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import com.mocharealm.bell.ui.screen.home.composables.HomeRailHover
import com.mocharealm.bell.ui.screen.home.composables.observeHomeRailHover
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import kotlin.math.abs

private val isWindows = System.getProperty("os.name").startsWith("Windows")
internal actual fun PointerEvent.isHighResolutionRailWheel(): Boolean {
    val wheel = awtEventOrNull as? MouseWheelEvent ?: return false
    // AWT exposes fractional rotation, not the hardware source.
    return abs(wheel.preciseWheelRotation - wheel.wheelRotation.toDouble()) > .001
}

internal actual fun PointerEvent.homeRailNativeHoverKind(): PointerEventType? {
    if (!isWindows || type != PointerEventType.Unknown) return null
    // CMP SyntheticEventSender forwards some original AWT events as Unknown.
    // Read their original meaning, without creating or consuming any events.
    return when ((awtEventOrNull as? MouseEvent)?.id) {
        MouseEvent.MOUSE_ENTERED -> PointerEventType.Enter
        MouseEvent.MOUSE_MOVED -> PointerEventType.Move
        MouseEvent.MOUSE_EXITED -> PointerEventType.Exit
        MouseEvent.MOUSE_RELEASED -> PointerEventType.Release
        else -> null
    }
}

// ComposeWindow delegates these listeners to its content component. Keep the
// point in content coordinates so child hit testing and frame insets don't
// affect the rail. Native device changes can reuse the last point.
internal class RailWindowMouse(
    private val hover: HomeRailHover,
    private val source: State<HomeRailPointerSource>,
    private val density: Float,
) : MouseAdapter() {
    private var rail: LayoutCoordinates? = null
    private var point: Offset? = null

    fun place(coordinates: LayoutCoordinates) {
        rail = coordinates
        refresh()
    }

    fun refresh() {
        hover.syncPointer(source.value) {
            val layout = rail ?: return@syncPointer false
            val cursor = point ?: return@syncPointer false
            layout.isAttached && layout.boundsInWindow().contains(cursor)
        }
    }

    fun position(mouse: java.awt.Point?) {
        point = mouse?.let { Offset(it.x * density, it.y * density) }
        refresh()
    }

    override fun mouseEntered(e: MouseEvent) = position(e.point)
    override fun mouseMoved(e: MouseEvent) = position(e.point)
    override fun mouseReleased(e: MouseEvent) = position(e.point)
    override fun mouseExited(e: MouseEvent) = position(null)
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal actual fun Modifier.syncHomeRailHover(
    hover: HomeRailHover,
    source: State<HomeRailPointerSource>,
): Modifier {
    val window = LocalAwtWindow.current
    if (!isWindows || window !is ComposeWindow) return observeHomeRailHover(hover, source)

    val density = LocalDensity.current.density
    val mouse = remember(window, hover, source, density) { RailWindowMouse(hover, source, density) }
    DisposableEffect(window, mouse) {
        window.addMouseListener(mouse)
        window.addMouseMotionListener(mouse)
        onDispose {
            window.removeMouseMotionListener(mouse)
            window.removeMouseListener(mouse)
            hover.clear()
        }
    }
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(mouse, focused) {
        mouse.position(if (focused) window.contentPane.getMousePosition(true) else null)
    }
    LaunchedEffect(mouse, source.value) { mouse.refresh() }
    return onGloballyPositioned(mouse::place)
}
