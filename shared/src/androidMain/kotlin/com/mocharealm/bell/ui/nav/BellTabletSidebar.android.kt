// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.kyant.shapes.Capsule
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.collapsed
import com.mocharealm.bell.resources.done_editing
import com.mocharealm.bell.resources.edit_sidebar
import com.mocharealm.bell.resources.expanded
import com.mocharealm.bell.resources.hide_sidebar
import com.mocharealm.bell.resources.home
import com.mocharealm.bell.resources.library
import com.mocharealm.bell.resources.pinned_items
import com.mocharealm.bell.resources.search
import com.mocharealm.bell.resources.settings_reset
import com.mocharealm.bell.resources.user_avatar
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.composables.MusicAccent
import com.mocharealm.bell.ui.composables.MusicArtwork
import com.mocharealm.bell.ui.composables.MusicIcon
import com.mocharealm.bell.ui.screen.library.LibraryEditing
import com.mocharealm.bell.ui.screen.library.LibrarySelectionCheck
import com.mocharealm.bell.ui.screen.library.librarySectionOptions
import com.mocharealm.bell.ui.screen.settings.SettingsAvatar
import io.github.neoruaa.glasmio.core.GlasmioMotion
import io.github.neoruaa.glasmio.core.IosTypography
import io.github.neoruaa.glasmio.core.LocalGlassColors
import io.github.neoruaa.glasmio.core.defaultGlassColors
import io.github.neoruaa.glasmio.glass.GlassSurface
import io.github.neoruaa.glasmio.icons.SfIcon
import io.github.neoruaa.glasmio.scaffold.GlasmioScaffold
import io.github.neoruaa.glasmio.ui.GlasmioSidebarRow
import io.github.neoruaa.glasmio.ui.GlasmioSidebarToggleIcon
import io.github.neoruaa.glasmio.ui.GlasmioSidebarToolbar
import io.github.neoruaa.glasmio.ui.GlasmioToolbarDefaults
import io.github.neoruaa.glasmio.ui.LocalGlasmioSidebarPressReset
import org.jetbrains.compose.resources.stringResource
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

@Composable
internal fun BellTabletSidebar(
    sidebar: BellSidebar,
    active: String,
    dark: Boolean,
    visible: Boolean,
    onSearch: () -> Unit,
    onTab: (String) -> Unit,
    onClose: () -> Unit,
    onEditingChange: (Boolean) -> Unit,
) {
    var libraryExpanded by rememberSaveable { mutableStateOf(true) }
    var pinsExpanded by rememberSaveable { mutableStateOf(true) }
    val editor = remember { LibraryEditing() }
    val editing = editor.mode != null
    val pinIds = remember(sidebar.pins) { sidebar.pins.map { it.id } }
    val savedSections = remember(sidebar.sections) { librarySectionOptions(sidebar.sections) }
    val sections = if (editing) editor.sections else savedSections.filter { it.shown }
    val scroll = rememberLazyListState()
    val byId = remember(sidebar.pins) { sidebar.pins.associateBy { it.id } }
    val orderedPins =
        if (editing) (editor.pinOrder + pinIds).distinct().mapNotNull(byId::get) else sidebar.pins
    val reorder =
        rememberReorderableLazyListState(scroll) { from, to ->
            val fromKey = from.key as? String ?: return@rememberReorderableLazyListState
            val toKey = to.key as? String ?: return@rememberReorderableLazyListState
            if (fromKey.startsWith("pin:") && toKey.startsWith("pin:")) {
                val order = orderedPins.map { it.id }
                editor.movePin(
                    order,
                    order.indexOf(fromKey.removePrefix("pin:")),
                    order.indexOf(toKey.removePrefix("pin:")),
                )
            } else {
                editor.moveSection(fromKey, toKey)
            }
        }
    LaunchedEffect(visible) {
        if (!visible && editor.mode != null) {
            editor.close()
            onEditingChange(false)
        }
    }
    val colors = defaultGlassColors(dark, MusicAccent)
    CompositionLocalProvider(LocalGlassColors provides colors, LocalMusicDark provides dark) {
        val editLabel = stringResource(Res.string.edit_sidebar)
        val doneLabel = stringResource(Res.string.done_editing)
        val hideLabel = stringResource(Res.string.hide_sidebar)
        val resetLabel = stringResource(Res.string.settings_reset)
        GlasmioScaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            containerColor = Color.Transparent,
            edgeBlur = true,
            topBar = {
                Box(Modifier.statusBarsPadding().padding(horizontal = 10.dp)) {
                    GlasmioSidebarToolbar(
                        leading = {
                            SidebarToolbarButton(
                                text = editLabel,
                                iconLabel = doneLabel,
                                showsText = !editing,
                                onClick = {
                                    if (editing) editor.finish(sidebar.actions)
                                    else editor.editSidebar(pinIds, sidebar.sections)
                                    onEditingChange(!editing)
                                },
                            ) {
                                MusicIcon("check", colors.accent, 20.dp)
                            }
                        },
                        trailing = {
                            SidebarToolbarButton(
                                text = resetLabel,
                                iconLabel = hideLabel,
                                showsText = editing,
                                onClick = {
                                    if (editing) editor.editSidebar(pinIds, emptyList())
                                    else onClose()
                                },
                            ) {
                                GlasmioSidebarToggleIcon()
                            }
                        },
                    )
                }
            },
            bottomBar = {
                Box(Modifier.navigationBarsPadding().padding(horizontal = 10.dp, vertical = 6.dp)) {
                    GlassSurface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = Capsule(),
                        onClick = if (editing) null else ({ sidebar.navigate(Routes.Settings) }),
                    ) {
                        GlasmioSidebarRow(
                            title = sidebar.accountName,
                            leading = {
                                SettingsAvatar(
                                    sidebar.accountName,
                                    sidebar.avatarUrl,
                                    stringResource(Res.string.user_avatar),
                                    28.dp,
                                )
                            },
                        )
                    }
                }
            },
        ) { padding ->
            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 10.dp),
                state = scroll,
                contentPadding = padding,
            ) {
                item("search") {
                    GlasmioSidebarRow(
                        stringResource(Res.string.search),
                        editing || active == Routes.Search,
                        onClick = onSearch.takeUnless { editing },
                        leading = { MusicIcon("search", colors.accent, 20.dp) },
                    )
                }
                item("home") {
                    GlasmioSidebarRow(
                        stringResource(Res.string.home),
                        editing || active == Routes.Home,
                        onClick = if (editing) null else ({ onTab(Routes.Home) }),
                        leading = { MusicIcon("music.house", colors.accent, 20.dp) },
                    )
                }
                item("library") {
                    SidebarGroupRow(
                        title = stringResource(Res.string.library),
                        icon = "square.stack",
                        expanded = libraryExpanded || editing,
                        selected = editing || active == Routes.Library,
                        onOpen = if (editing) null else ({ onTab(Routes.Library) }),
                        onToggle = if (editing) null else ({ libraryExpanded = !libraryExpanded }),
                    )
                }
                if (libraryExpanded || editing) {
                    if (orderedPins.isNotEmpty()) {
                        item("pins") {
                            SidebarGroupRow(
                                title = stringResource(Res.string.pinned_items),
                                icon = "pin",
                                expanded = pinsExpanded || editing,
                                selected = editing,
                                onToggle =
                                    if (editing) null else ({ pinsExpanded = !pinsExpanded }),
                            )
                        }
                        if (pinsExpanded || editing) {
                            items(orderedPins, key = { "pin:${it.id}" }) { pin ->
                                ReorderableItem(reorder, "pin:${pin.id}", enabled = editing) {
                                    GlasmioSidebarRow(
                                        title = pin.name,
                                        selected = editing || active == "album:${pin.id}",
                                        onClick =
                                            if (editing) null
                                            else ({ sidebar.actions.openItem(pin, false) }),
                                        contentIndent = 16.dp,
                                        leading = {
                                            MusicArtwork(
                                                sidebar.artwork,
                                                pin,
                                                Modifier.size(24.dp),
                                                sidebar.actions.loadArtwork,
                                                radius = 5.dp,
                                                showBorder = false,
                                                animateSharedArtwork = false,
                                            )
                                        },
                                        trailing = {
                                            if (editing)
                                                SidebarReorderHandle(Modifier.draggableHandle())
                                        },
                                        leadingControl = {
                                            SidebarSelection(
                                                editing,
                                                pin.id !in editor.removedPins,
                                                pin.name,
                                            ) {
                                                editor.setPinShown(pin.id, it)
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                    items(sections, key = { it.section.route }) { option ->
                        val section = option.section
                        ReorderableItem(reorder, section.route, enabled = editing) {
                            val title = stringResource(section.title)
                            GlasmioSidebarRow(
                                title = title,
                                selected = editing || active == section.route,
                                onClick =
                                    if (editing) null else ({ sidebar.navigate(section.route) }),
                                leading = { MusicIcon(section.icon, colors.accent, 20.dp) },
                                trailing = {
                                    if (editing) SidebarReorderHandle(Modifier.draggableHandle())
                                },
                                leadingControl = {
                                    SidebarSelection(editing, option.shown, title) {
                                        editor.setSectionShown(section, it)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SidebarReorderHandle(modifier: Modifier) {
    Box(modifier.size(25.dp), contentAlignment = Alignment.Center) {
        MusicIcon("grabber", LocalGlassColors.current.secondaryContent, 17.dp)
    }
}

@Composable
private fun SidebarSelection(
    editing: Boolean,
    checked: Boolean,
    label: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    AnimatedVisibility(
        editing,
        enter = expandHorizontally(expandFrom = Alignment.Start) + fadeIn(),
        exit = shrinkHorizontally(shrinkTowards = Alignment.Start) + fadeOut(),
    ) {
        Box(Modifier.width(30.dp), contentAlignment = Alignment.CenterStart) {
            LibrarySelectionCheck(checked, label) {
                if (editing) onCheckedChange(it)
            }
        }
    }
}

@Composable
private fun SidebarToolbarButton(
    text: String,
    iconLabel: String,
    showsText: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    val height = GlasmioToolbarDefaults.ControlHeight
    val style = IosTypography.body
    val measurer = rememberTextMeasurer()
    val textWidth =
        with(LocalDensity.current) {
            measurer.measure(text, style, maxLines = 1, softWrap = false).size.width.toDp()
        }
    val expandedWidth = maxOf(height, textWidth + 32.dp)
    val fraction =
        animateFloatAsState(
            targetValue = if (showsText) 1f else 0f,
            animationSpec = GlasmioMotion.spring(),
            label = "Sidebar glass button",
        )
    val label = if (showsText) text else iconLabel
    val width = height + (expandedWidth - height) * fraction.value.coerceIn(0f, 1f)
    GlassSurface(
        modifier = Modifier.width(width).height(height).semantics { contentDescription = label },
        shape = Capsule(),
        morphProgress = fraction,
        morphCaptureWidth = height,
        pressResetKey = LocalGlasmioSidebarPressReset.current,
        onClick = onClick,
    ) {
        Box(Modifier.graphicsLayer { alpha = (1f - 2f * fraction.value).coerceIn(0f, 1f) }) {
            icon()
        }
        Text(
            text,
            modifier =
                Modifier.graphicsLayer {
                        alpha = (2f * fraction.value - 1f).coerceIn(0f, 1f)
                    }
                    .clearAndSetSemantics {},
            style = style,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun SidebarGroupRow(
    title: String,
    icon: String,
    expanded: Boolean,
    selected: Boolean = false,
    onOpen: (() -> Unit)? = null,
    onToggle: (() -> Unit)?,
) {
    val colors = LocalGlassColors.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val rotation by
        animateFloatAsState(
            if (!expanded) 0f else if (rtl) -90f else 90f,
            label = "Sidebar disclosure",
        )
    val state = stringResource(if (expanded) Res.string.expanded else Res.string.collapsed)
    GlasmioSidebarRow(
        title = title,
        selected = selected,
        onClick = onOpen ?: onToggle,
        modifier =
            if (onOpen == null && onToggle != null) Modifier.semantics { stateDescription = state }
            else Modifier,
        leading = { MusicIcon(icon, colors.accent, 20.dp) },
        trailing = {
            Box(
                modifier =
                    Modifier.size(22.dp)
                        .then(
                            if (onOpen != null && onToggle != null) {
                                Modifier.clickable(role = Role.Button, onClick = onToggle)
                                    .semantics {
                                        contentDescription = title
                                        stateDescription = state
                                    }
                            } else Modifier
                        ),
                contentAlignment = Alignment.CenterEnd,
            ) {
                SfIcon(
                    "chevron.forward",
                    null,
                    size = 12.dp,
                    tint = colors.secondaryContent,
                    mirrored = true,
                    modifier = Modifier.graphicsLayer { rotationZ = rotation },
                )
            }
        },
    )
}
