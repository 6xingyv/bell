// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.shapes.RoundedRectangle
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.collapsed
import com.mocharealm.bell.resources.expanded
import com.mocharealm.bell.ui.nav.traceBellUi
import io.github.neoruaa.glasmio.core.GlassColors
import io.github.neoruaa.glasmio.core.LocalGlassColors
import io.github.neoruaa.glasmio.core.defaultGlassColors
import io.github.neoruaa.glasmio.glass.GlasmioBackdropHost
import io.github.neoruaa.glasmio.glass.GlasmioBackdropProvider
import io.github.neoruaa.glasmio.glass.GlasmioMenuAnchorState
import io.github.neoruaa.glasmio.glass.GlassSurface
import io.github.neoruaa.glasmio.glass.GlassSurfaceStyle
import io.github.neoruaa.glasmio.glass.LocalBlurBackdrop
import io.github.neoruaa.glasmio.glass.LocalGlassBackdrop
import io.github.neoruaa.glasmio.glass.glasmioMenuAnchor
import io.github.neoruaa.glasmio.glass.rememberGlasmioMenuAnchorState
import io.github.neoruaa.glasmio.glass.rememberRasterizedBackdrop
import io.github.neoruaa.glasmio.glass.render.Backdrop
import io.github.neoruaa.glasmio.glass.render.backdrops.layerBackdrop
import io.github.neoruaa.glasmio.glass.render.backdrops.rememberLayerBackdrop
import io.github.neoruaa.glasmio.glass.trackBackdropPosition
import io.github.neoruaa.glasmio.ui.GlasmioAlertButtonRole
import io.github.neoruaa.glasmio.ui.GlasmioAlertButtonSpec
import io.github.neoruaa.glasmio.ui.GlasmioAlertDialog
import io.github.neoruaa.glasmio.ui.GlasmioBottomSheet
import io.github.neoruaa.glasmio.ui.GlasmioCascadingMenu
import io.github.neoruaa.glasmio.ui.GlasmioCascadingMenuItem
import org.jetbrains.compose.resources.stringResource

@Composable
actual fun MusicBackdrop(
    background: @Composable () -> Unit,
    content: @Composable () -> Unit,
    overlay: @Composable BoxScope.() -> Unit,
) {
    val pageMaterial = LocalGlassBackdrop.current
    GlasmioBackdropHost(
        Modifier.fillMaxSize(),
        sampledContent = {
            background()
            GlasmioBackdropProvider(pageMaterial) { content() }
        },
        overlayContent = { overlay() },
    )
}

@Composable
private fun musicGlassColors(): GlassColors =
    defaultGlassColors(LocalMusicDark.current, MusicAccent)

@Composable
actual fun MusicGlass(
    modifier: Modifier,
    radius: Dp,
    click: (() -> Unit)?,
    onVisualBoundsChanged: ((androidx.compose.ui.geometry.Rect) -> Unit)?,
    drawGlass: Boolean,
    content: @Composable BoxScope.() -> Unit,
) {
    val dark = LocalMusicDark.current
    val colors = musicGlassColors()
    CompositionLocalProvider(
        LocalGlassColors provides colors,
        LocalContentColor provides colors.content,
    ) {
        GlassSurface(
            modifier = modifier,
            shape = RoundedRectangle(radius),
            style = GlassSurfaceStyle.Navigation,
            onClick = click,
            drawMaterial = drawGlass,
            onVisualBoundsChanged =
                onVisualBoundsChanged?.let { callback ->
                    { bounds, _ -> callback(bounds) }
                },
            content = content,
        )
    }
}

/** Same menu, row metrics and quick-action header as the Text Editing sample. */
@Composable
internal actual fun MusicNativeMenu(
    actions: List<MusicMenuAction>,
    anchor: GlasmioMenuAnchorState,
    backdrop: io.github.neoruaa.glasmio.glass.render.Backdrop,
    title: String,
    onTriggerAlphaChanged: ((Float) -> Unit)?,
    dismiss: () -> Unit,
) {
    val text_collapsed = stringResource(Res.string.collapsed)
    val text_expanded = stringResource(Res.string.expanded)

    LaunchedEffect(Unit) { traceBellUi({ "Bell.Menu.Open" }) {} }
    RequireMusicMenuRecording(backdrop)
    val colors = LocalGlassColors.current
    fun adapt(action: MusicMenuAction): GlasmioCascadingMenuItem =
        GlasmioCascadingMenuItem(
            title = action.title,
            destructive = action.destructive,
            separatorBefore = action.separatorBefore,
            enabled = action.enabled,
            subtitle = action.subtitle,
            onClick = action.action,
            children = action.children.map(::adapt),
            checked = action.selected,
            icon =
                if (action.icon.isEmpty() && !action.hasAvatar) null
                else {
                    {
                        if (action.hasAvatar)
                            Box(
                                Modifier.size(20.dp)
                                    .clip(CircleShape)
                                    .background(colors.content.copy(alpha = .08f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                MusicIcon("music.microphone", colors.secondaryContent, 15.dp)
                                coil3.compose.AsyncImage(
                                    action.avatarUrl,
                                    action.title,
                                    Modifier.fillMaxSize(),
                                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                )
                            }
                        else
                            MusicIcon(
                                action.icon,
                                if (action.destructive) colors.destructive else colors.content,
                                20.dp,
                            )
                    }
                },
        )
    val quick = actions.filter { it.quick }
    GlasmioCascadingMenu(
        anchorBounds = anchor.bounds,
        menuAnchorState = anchor,
        items = actions.filterNot { it.quick }.map(::adapt),
        title = title,
        expandedDescription = text_expanded,
        collapsedDescription = text_collapsed,
        onDismiss = dismiss,
        onTriggerAlphaChanged = onTriggerAlphaChanged,
        backdrop = backdrop,
        useAccentIcons = false,
        itemHeight = 40.dp,
        separatorHeight = 21.dp,
        headerActions = quick.map(::adapt),
    )
}

private class MusicMenuRecording(
    val backdrop: Backdrop,
    val consumers: MutableIntState,
)

private val LocalMusicMenuRecording = staticCompositionLocalOf<MusicMenuRecording?> { null }

@Composable
internal fun RequireMusicMenuRecording(backdrop: Backdrop = LocalBlurBackdrop.current) {
    val recording = LocalMusicMenuRecording.current?.takeIf { it.backdrop === backdrop } ?: return
    DisposableEffect(recording) {
        recording.consumers.intValue++
        onDispose { recording.consumers.intValue-- }
    }
}

@Composable
actual fun MusicMenuSource(content: @Composable () -> Unit) {
    val source = rememberLayerBackdrop()
    val consumers = remember { mutableIntStateOf(0) }
    val needsBackdrop = consumers.intValue > 0
    val popupSource = rememberRasterizedBackdrop(source, enabled = needsBackdrop)
    val owner = remember(popupSource, consumers) { MusicMenuRecording(popupSource, consumers) }
    // No page/player replay while no popup consumes it. With a popup, record once and
    // replay the same live display list, preserving dynamic cross-window sampling.
    val recording =
        if (needsBackdrop) Modifier.layerBackdrop(source, reuseContent = true) else Modifier
    CompositionLocalProvider(
        LocalBlurBackdrop provides popupSource,
        LocalMusicMenuRecording provides owner,
    ) {
        Box(Modifier.fillMaxSize().then(recording).trackBackdropPosition(source)) { content() }
    }
}

@Composable
actual fun MusicActionSheet(
    title: String,
    dismiss: () -> Unit,
    expanded: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    RequireMusicMenuRecording()
    val colors = musicGlassColors()
    CompositionLocalProvider(
        LocalGlassColors provides colors,
        LocalContentColor provides colors.content,
    ) {
        GlasmioBottomSheet(
            onDismissRequest = dismiss,
            title = title,
            fitContent = !expanded,
            backdrop = LocalBlurBackdrop.current,
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                MusicText(title, 22, weight = androidx.compose.ui.text.font.FontWeight.Bold)
                Spacer(Modifier.height(20.dp))
                content()
            }
        }
    }
}

@Composable
actual fun MusicDeleteAlert(
    visible: Boolean,
    title: String,
    message: String,
    cancelLabel: String,
    deleteLabel: String,
    enabled: Boolean,
    dismiss: () -> Unit,
    confirm: () -> Unit,
) {
    val colors = musicGlassColors()
    CompositionLocalProvider(
        LocalGlassColors provides colors,
        LocalContentColor provides colors.content,
    ) {
        val backdrop = LocalBlurBackdrop.current
        GlasmioAlertDialog(
            visible = visible,
            onDismissRequest = dismiss,
            title = title,
            message = message,
            backdrop = backdrop,
            buttons =
                listOf(
                    GlasmioAlertButtonSpec(cancelLabel, dismiss, GlasmioAlertButtonRole.Cancel),
                    GlasmioAlertButtonSpec(
                        deleteLabel,
                        confirm,
                        GlasmioAlertButtonRole.Destructive,
                        enabled = enabled,
                    ),
                ),
        ) {
            // The sample retains the dialog while its exit motion runs. Record
            // the backdrop for that lifetime, then release it with the window.
            RequireMusicMenuRecording(backdrop)
        }
    }
}

@Composable
internal actual fun rememberBellMenuAnchor(): GlasmioMenuAnchorState = rememberGlasmioMenuAnchorState()

@Composable
internal actual fun Modifier.bellMenuAnchor(anchor: GlasmioMenuAnchorState, transferForeground: Boolean): Modifier =
    glasmioMenuAnchor(anchor, transferForeground = transferForeground)
