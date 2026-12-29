// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.home.composables

import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.*
import com.mocharealm.bell.ui.screen.home.HomeRailPointerSource
import com.mocharealm.bell.ui.screen.home.homeRailNativeHoverKind
import com.mocharealm.bell.ui.screen.home.isHighResolutionRailWheel
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.time.Duration.Companion.milliseconds

internal class HomeRailHover {
    var hovering by mutableStateOf(false)
        private set
    private var gesture: TimeMark? = null

    fun clear() {
        hovering = false
    }

    // Windows can report a device change without a new Compose Enter or Move.
    fun syncPointer(source: HomeRailPointerSource, cursorInside: () -> Boolean) {
        hovering = source != HomeRailPointerSource.NonMouse && cursorInside()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    fun observe(input: PointerEvent, width: Int, height: Int, source: HomeRailPointerSource) {
        if (source == HomeRailPointerSource.NonMouse) {
            clear()
            return
        }
        val kind = input.homeRailNativeHoverKind() ?: input.type
        if (kind == PointerEventType.PanStart || kind == PointerEventType.PanMove || kind == PointerEventType.PanEnd ||
            (kind == PointerEventType.Press && input.changes.any { it.type == PointerType.Touch }) ||
            (source == HomeRailPointerSource.Compatibility &&
                kind == PointerEventType.Scroll && input.isHighResolutionRailWheel())) {
            if (source == HomeRailPointerSource.Compatibility) gesture = TimeSource.Monotonic.markNow()
            hovering = false
            return
        }
        when (kind) {
            PointerEventType.Exit -> {
                hovering = false
            }
            PointerEventType.Enter, PointerEventType.Move, PointerEventType.Release, PointerEventType.Scroll -> {
                if (kind == PointerEventType.Scroll && source != HomeRailPointerSource.Mouse) return
                if (input.changes.any { it.type == PointerType.Mouse && it.pressed }) return
                val inside = input.changes.any {
                    it.type == PointerType.Mouse &&
                        it.position.x >= 0f && it.position.x < width &&
                        it.position.y >= 0f && it.position.y < height
                }
                // Do not drop the only geometric arrival while that source is unknown.
                // Release also restores hover if a held mouse entered the rail.
                val available = source != HomeRailPointerSource.Compatibility ||
                    gesture?.elapsedNow()?.let { it >= 260.milliseconds } != false
                hovering = inside && available
            }
        }
    }
}

internal fun Modifier.observeHomeRailHover(
    hover: HomeRailHover,
    source: State<HomeRailPointerSource>,
): Modifier = pointerInput(hover, source) {
    try {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Final)
                hover.observe(event, size.width, size.height, source.value)
            }
        }
    } finally {
        hover.clear()
    }
}
