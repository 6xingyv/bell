// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.home.composables

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.home_rail_scroll_next
import com.mocharealm.bell.resources.home_rail_scroll_previous
import com.mocharealm.bell.ui.screen.home.HomeRailPointerSource
import com.mocharealm.bell.ui.screen.home.rememberHomeRailPointerSource
import com.mocharealm.bell.ui.screen.home.syncHomeRailHover
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

private val RailPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 12.dp)

@Composable
internal fun HomeAlbumRail(
    state: LazyListState,
    arrowAnchorHeight: Dp,
    arrowAnchorTopInset: Dp = 0.dp,
    content: LazyListScope.() -> Unit,
) {
    val hover = remember { HomeRailHover() }
    val scope = rememberCoroutineScope()
    val fling = rememberSnapFlingBehavior(state, snapPosition = SnapPosition.Start)
    // Desktop wheel bursts can end without a fling. Wait for quiet before
    // settling the nearest card, leaving the two padded endpoints alone.
    LaunchedEffect(state) {
        snapshotFlow {
            if (state.isScrollInProgress || !state.canScrollBackward || !state.canScrollForward ||
                state.firstVisibleItemScrollOffset == 0
            ) null else state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset
        }.collectLatest { position ->
            if (position == null) return@collectLatest
            delay(120)
            val info = state.layoutInfo
            val first = info.visibleItemsInfo.firstOrNull { it.index == position.first } ?: return@collectLatest
            val stride = first.size + info.mainAxisItemSpacing
            val target = first.index + if (position.second * 2 >= stride) 1 else 0
            // The animation sets isScrollInProgress itself. Keep it outside
            // collectLatest so it cannot cancel itself on its first frame.
            launch { state.animateScrollToItem(target) }
        }
    }
    val pointerSource = rememberHomeRailPointerSource()
    // A promoted touch or touchpad pointer can still look like Mouse to AWT.
    // Keep geometric hover and native modality separate so only hover drives hits.
    val showMouseArrows = hover.hovering && pointerSource.value != HomeRailPointerSource.NonMouse
    val back = showMouseArrows && state.canScrollBackward
    val next = showMouseArrows && state.canScrollForward
    Box(
        Modifier.fillMaxWidth().clipToBounds()
            .syncHomeRailHover(hover, pointerSource),
    ) {
        LazyRow(
            Modifier.fillMaxWidth(), state = state, flingBehavior = fling,
            contentPadding = RailPadding,
            horizontalArrangement = Arrangement.spacedBy(12.dp), content = content,
        )
        if (back || next) {
            fun page(forward: Boolean) {
                val info = state.layoutInfo
                val index = state.firstVisibleItemIndex
                val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return
                val spacing = info.mainAxisItemSpacing
                val viewport = info.viewportEndOffset - info.viewportStartOffset -
                    info.beforeContentPadding - info.afterContentPadding
                if (viewport <= 0 || item.size <= 0) return
                // Cards in a rail are equally wide. Keep one complete card
                // between pages and let LazyRow clamp the last page to its end.
                val step = ((viewport + spacing) / (item.size + spacing) - 1).coerceAtLeast(1)
                val firstFull = if (state.firstVisibleItemScrollOffset > 0) index + 1 else index
                val target = if (forward) index + step else firstFull - step
                scope.launch { state.animateScrollToItem(target.coerceIn(0, info.totalItemsCount - 1)) }
            }
            BoxWithConstraints(Modifier.matchParentSize()) {
                val center = RailPadding.calculateTopPadding() + arrowAnchorTopInset + arrowAnchorHeight / 2
                for (forward in listOf(false, true)) {
                    val visible = if (forward) next else back
                    if (!visible) continue
                    androidx.compose.runtime.key(forward) {
                        val margin = minOf(8.dp, maxWidth / 8)
                        val width = minOf(36.dp, maxWidth / 2 - margin)
                        val height = minOf(56.dp, maxHeight)
                        val top = (center - height / 2).coerceIn(0.dp, maxHeight - height)
                        val position = if (forward) Modifier.align(Alignment.TopEnd).padding(end = margin, top = top)
                            else Modifier.align(Alignment.TopStart).padding(start = margin, top = top)
                        HomeRailArrow(forward, position.width(width).height(height), state, fling) {
                            page(forward)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeRailArrow(
    forward: Boolean,
    modifier: Modifier,
    state: LazyListState,
    fling: FlingBehavior,
    onClick: () -> Unit,
) {
    val label = stringResource(if (forward) Res.string.home_rail_scroll_next else Res.string.home_rail_scroll_previous)
    val direction = LocalLayoutDirection.current
    val pointsRight = forward == (direction == LayoutDirection.Ltr)
    Canvas(
        modifier.clip(CircleShape)
            .scrollable(
                state, Orientation.Horizontal,
                reverseDirection = ScrollableDefaults.reverseDirection(direction, Orientation.Horizontal, false),
                flingBehavior = fling,
            )
            .semantics { contentDescription = label }
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        // Paint both the contrast surface and the chevron in the same layer.
        drawRect(Color(0xE6222226))
        val dx = 4.dp.toPx() * if (pointsRight) 1f else -1f
        val dy = 8.dp.toPx()
        val tip = center + Offset(dx, 0f)
        val stroke = 2.5.dp.toPx()
        drawLine(Color.White, center + Offset(-dx, -dy), tip, stroke, StrokeCap.Round)
        drawLine(Color.White, center + Offset(-dx, dy), tip, stroke, StrokeCap.Round)
    }
}
