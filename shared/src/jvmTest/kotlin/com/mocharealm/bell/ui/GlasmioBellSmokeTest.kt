// SPDX-License-Identifier: LicenseRef-Mocha-1.0
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.mocharealm.bell.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.SearchRepository
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.app_volume_unavailable
import com.mocharealm.bell.resources.edit_sidebar
import com.mocharealm.bell.resources.home_rail_scroll_next
import com.mocharealm.bell.resources.home_rail_scroll_previous
import com.mocharealm.bell.resources.library
import com.mocharealm.bell.resources.mute
import com.mocharealm.bell.resources.retry_app_volume
import com.mocharealm.bell.resources.unmute
import com.mocharealm.bell.ui.composables.BellTheme
import com.mocharealm.bell.ui.composables.DesktopAppVolume
import com.mocharealm.bell.ui.composables.DesktopAppVolumeProvider
import com.mocharealm.bell.ui.composables.MusicArtworkState
import com.mocharealm.bell.ui.composables.MusicHeader
import com.mocharealm.bell.ui.composables.MusicHeaderAction
import com.mocharealm.bell.ui.composables.rememberDeviceVolume
import com.mocharealm.bell.ui.nav.BellDesktopCaptionInsets
import com.mocharealm.bell.ui.nav.BellDesktopNavigation
import com.mocharealm.bell.ui.nav.BellDesktopSidebarMaterial
import com.mocharealm.bell.ui.nav.BellSidebar
import com.mocharealm.bell.ui.nav.LocalBellDesktopCaptionInsets
import com.mocharealm.bell.ui.nav.LocalBellDesktopSidebarMaterial
import com.mocharealm.bell.ui.nav.MusicNavigationHost
import com.mocharealm.bell.ui.nav.Routes
import com.mocharealm.bell.ui.nav.playerForegroundTop
import com.mocharealm.bell.ui.screen.album.composables.overviewAnnotatedText
import com.mocharealm.bell.ui.screen.home.HomeRailPointerSource
import com.mocharealm.bell.ui.screen.home.RailWindowMouse
import com.mocharealm.bell.ui.screen.home.composables.HomeAlbumRail
import com.mocharealm.bell.ui.screen.home.composables.HomeRailHover
import com.mocharealm.bell.ui.screen.library.LibraryActions
import com.mocharealm.bell.ui.screen.player.BellPlayerForeground
import com.mocharealm.bell.ui.screen.player.PlayerControlOverlay
import com.mocharealm.bell.ui.screen.player.PlayerPanel
import com.mocharealm.bell.ui.screen.player.PlayerVolumeControls
import com.mocharealm.bell.ui.screen.search.SearchActions
import com.mocharealm.bell.ui.screen.search.SearchLibraryState
import com.mocharealm.bell.ui.screen.search.SearchViewModel
import com.mocharealm.bell.ui.screen.settings.SettingsAppearance
import com.mocharealm.bell.ui.screen.settings.SettingsGroupedList
import com.mocharealm.bell.ui.screen.settings.SettingsListRow
import com.mocharealm.bell.ui.screen.settings.SettingsNativeSwitch
import java.awt.Canvas
import java.awt.Component
import java.awt.Container
import java.awt.GraphicsEnvironment
import java.awt.event.MouseEvent
import java.util.UUID
import java.util.prefs.Preferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.compose.resources.getString

class GlasmioBellSmokeTest {
    @Test
    @OptIn(androidx.compose.runtime.tooling.ComposeToolingApi::class)
    fun windowMouseShowsArrowOverNestedRail() = runBlocking(Dispatchers.Main.immediate) {
        if (GraphicsEnvironment.isHeadless() || !System.getProperty("os.name").startsWith("Windows")) return@runBlocking
        val next = getString(Res.string.home_rail_scroll_next)
        val window = ComposeWindow()
        fun target(c: Component): Component? {
            if (c.mouseMotionListeners.any { it is RailWindowMouse }) return c
            return (c as? Container)?.components?.firstNotNullOfOrNull(::target)
        }
        fun hasArrow(node: SemanticsNode): Boolean =
            (node.hasLabel(next) && !node.boundsInRoot.isEmpty) || node.children.any(::hasArrow)
        fun visible() = window.semanticsOwners.any { hasArrow(it.unmergedRootSemanticsNode) }
        try {
            window.setBounds(-8000, -8000, 640, 360)
            window.isAutoRequestFocus = false
            window.setContent {
                BellTheme(dark = true) {
                    androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize()) {
                        item {
                            HomeAlbumRail(rememberLazyListState(), 140.dp) {
                                items(10) { Box(Modifier.size(140.dp).clickable {}) }
                            }
                        }
                    }
                }
            }
            window.isVisible = true
            withTimeout(10000) {
                while (target(window) == null) delay(30)
                val component = checkNotNull(target(window))
                fun move(y: Int) = component.dispatchEvent(
                    MouseEvent(component, MouseEvent.MOUSE_MOVED, System.currentTimeMillis(), 0, 100, y, 0, false),
                )
                move(90)
                while (!visible()) delay(30)
                move(250)
                while (visible()) delay(30)
            }
        } finally {
            window.dispose()
        }
    }

    @Test
    fun windowMouseTracksMovementWithoutComposePointerEvents() {
        val source = mutableStateOf(HomeRailPointerSource.Mouse)
        val hover = HomeRailHover()
        val mouse = RailWindowMouse(hover, source, 1.5f)
        val canvas = Canvas()
        fun move(y: Int) = mouse.mouseMoved(MouseEvent(canvas, MouseEvent.MOUSE_MOVED, 0L, 0, 60, y, 0, false))
        val scene = ImageComposeScene(640, 360, Density(1.5f), LayoutDirection.Ltr) {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.size(140.dp).onGloballyPositioned(mouse::place))
            }
        }
        try {
            scene.render(16_666_667L).close()
            move(180)
            assertFalse(hover.hovering)
            move(100)
            assertTrue(hover.hovering)
            source.value = HomeRailPointerSource.NonMouse
            move(90)
            assertFalse(hover.hovering)
            source.value = HomeRailPointerSource.Mouse
            mouse.refresh()
            assertTrue(hover.hovering)
            move(140)
            assertFalse(hover.hovering)
        } finally {
            scene.close()
        }
    }

    @Test
    fun homeRailArrowsCenterOnWholeRecommendationAndOnlyOnShelfCover() = runBlocking {
        val next = getString(Res.string.home_rail_scroll_next)
        fun checkCenter(height: Int, inset: Int, itemHeight: Int, expected: Float) {
            val scene = ImageComposeScene(640, 540, Density(1.5f), LayoutDirection.Ltr) {
                BellTheme(dark = false) {
                    Box(Modifier.fillMaxSize()) {
                        HomeAlbumRail(rememberLazyListState(), height.dp, inset.dp) {
                            items(10) { Box(Modifier.size(156.dp, itemHeight.dp)) }
                        }
                    }
                }
            }
            try {
                scene.render(0L).close()
                scene.sendPointerEvent(PointerEventType.Move, Offset(240f, 100f), type = PointerType.Mouse)
                repeat(4) { scene.render((it + 1) * 16_666_667L).close() }
                val arrow = scene.nodes().single { it.hasLabel(next) }
                assertEquals(expected, arrow.boundsInRoot.center.y, 1f)
            } finally {
                scene.close()
            }
        }
        checkCenter(320, 10, 330, 261f)
        checkCenter(156, 0, 205, 123f)
    }

    @Test
    fun mouseMovementShowsHomeRailArrow() = runBlocking {
        val previous = getString(Res.string.home_rail_scroll_previous)
        val next = getString(Res.string.home_rail_scroll_next)
        val list = androidx.compose.foundation.lazy.LazyListState()
        val scene = ImageComposeScene(640, 360, Density(1.5f), LayoutDirection.Ltr) {
            BellTheme(dark = false) {
                Box(Modifier.fillMaxSize()) {
                    HomeAlbumRail(list, 140.dp) {
                        items(10) { Box(Modifier.size(140.dp).clickable {}) }
                    }
                }
            }
        }
        try {
            var time = 0L
            fun render() {
                time += 16_666_667L
                scene.render(time).close()
            }
            fun move(y: Float) {
                scene.sendPointerEvent(PointerEventType.Move, Offset(240f, y), type = PointerType.Mouse)
                repeat(18) { render() }
            }
            render()
            move(100f)
            val button = scene.nodes().single { it.hasLabel(next) }
            val arrow = button.boundsInRoot
            assertFalse(arrow.isEmpty)
            assertFalse(scene.nodes().any { it.hasLabel(previous) })
            // A semantics node can exist while its whole graphics layer is transparent.
            scene.render(time + 1L).use { image ->
                org.jetbrains.skia.Bitmap().use { bitmap ->
                    check(bitmap.allocN32Pixels(image.width, image.height))
                    check(image.readPixels(bitmap))
                    val colors = mutableSetOf<Int>()
                    for (y in arrow.top.toInt() until arrow.bottom.toInt()) {
                        for (x in arrow.left.toInt() until arrow.right.toInt()) {
                            colors.add(bitmap.getColor(x, y))
                        }
                    }
                    assertTrue(colors.any { (it and 0xff) < 100 }, "missing arrow surface")
                    assertTrue(colors.any { (it and 0xff) > 250 }, "missing chevron")
                }
            }
            scene.sendPointerEvent(PointerEventType.Press, arrow.center, type = PointerType.Mouse)
            scene.sendPointerEvent(PointerEventType.Release, arrow.center, type = PointerType.Mouse)
            repeat(50) { render() }
            assertTrue(scene.nodes().any { it.hasLabel(previous) }, "paging reveals the back button")
            assertEquals(1, list.firstVisibleItemIndex)
            assertEquals(0, list.firstVisibleItemScrollOffset, "next page should align to a card")
            val back = scene.nodes().single { it.hasLabel(previous) }.boundsInRoot.center
            scene.sendPointerEvent(PointerEventType.Press, back, type = PointerType.Mouse)
            scene.sendPointerEvent(PointerEventType.Release, back, type = PointerType.Mouse)
            repeat(50) { render() }
            assertEquals(0, list.firstVisibleItemIndex)
            assertEquals(0, list.firstVisibleItemScrollOffset)
            // No fling follows this partial scroll, just like a desktop wheel burst.
            list.dispatchRawDelta(160f)
            repeat(3) { render() }
            delay(180)
            repeat(50) { render() }
            assertEquals(1, list.firstVisibleItemIndex)
            assertEquals(0, list.firstVisibleItemScrollOffset, "idle rail should snap to the closest card")
            move(320f)
            assertFalse(scene.nodes().any { it.hasLabel(next) || it.hasLabel(previous) }, "mouse outside rail")
        } finally {
            scene.close()
        }
    }

    @Test
    fun desktopSettingsUseTheLiveGlasmioControl() {
        val enabled = mutableStateOf(false)
        val scene = ImageComposeScene(420, 240, Density(1f), LayoutDirection.Ltr) {
            BellTheme(dark = true) {
                SettingsAppearance(dark = true) {
                    SettingsGroupedList {
                        SettingsListRow(
                            title = "Spatial audio",
                            trailing = {
                                SettingsNativeSwitch(enabled.value, { enabled.value = it })
                            },
                        )
                    }
                }
            }
        }
        fun allNodes(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::allNodes)
        fun toggle() = scene.semanticsOwners.flatMap { allNodes(it.unmergedRootSemanticsNode) }
            .single { SemanticsProperties.ToggleableState in it.config }
        try {
            scene.render(16_666_667L).close()
            assertEquals(ToggleableState.Off, toggle().config[SemanticsProperties.ToggleableState])
            assertTrue(toggle().config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            scene.render(33_333_334L).close()
            assertEquals(ToggleableState.On, toggle().config[SemanticsProperties.ToggleableState])
        } finally {
            scene.close()
        }
    }

    @Test
    fun desktopNavigationUsesAndroidDockAndTabletSidebar() = runBlocking(Dispatchers.Main.immediate) {
        val libraryLabel = getString(Res.string.library)
        val account = "Desktop navigation test account"
        val edit = getString(Res.string.edit_sidebar)
        val headerAction = "Caption-safe header action"
        for ((width, height, tablet) in listOf(Triple(390, 780, false), Triple(1801, 1399, true))) {
            val pixelScale = if (tablet) 1.5f else 1f
            val nativeSidebarStates = mutableListOf<Boolean>()
            val material = BellDesktopSidebarMaterial(onSidebarVisibleChanged = { nativeSidebarStates.add(it) })
            val route = mutableStateOf(Routes.Home)
            val navigation = BellDesktopNavigation()
            val owner = object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry(this)
            }
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
            val model = SearchViewModel(
                object : SearchRepository {
                    override suspend fun search(session: Session, term: String, favorites: Boolean): List<Item> =
                        emptyList()
                },
                MutableStateFlow(null),
                MutableStateFlow(emptyList()),
                MutableStateFlow(emptyList()),
                MutableStateFlow(SearchLibraryState()),
                SearchActions({}, { _, _ -> }, { Job().apply { complete() } }, {}, {}, {}, { _, _, _ -> null }),
            )
            val scene = ImageComposeScene(
                width, height, Density(pixelScale), LayoutDirection.Ltr,
                coroutineContext = Dispatchers.Main.immediate,
            ) {
                CompositionLocalProvider(
                    LocalLifecycleOwner provides owner,
                    LocalBellDesktopCaptionInsets provides BellDesktopCaptionInsets(
                        topBarRight = 140.dp,
                        topBarHeight = 42.dp,
                        sidebarLeft = 80.dp,
                        sidebarTop = 34.dp,
                    ),
                    LocalBellDesktopSidebarMaterial provides material,
                ) {
                    navigation.Content {
                        BellTheme(dark = false) {
                            MusicNavigationHost(
                                route = route.value,
                                backStack = if (route.value == Routes.Home) listOf(Routes.Home) else listOf(Routes.Home, route.value),
                                selectedTab = route.value,
                                searchModel = model,
                                header = {
                                    MusicHeader(
                                        it,
                                        root = true,
                                        actions = listOf(MusicHeaderAction("caption-action", "ellipsis", headerAction)),
                                    )
                                },
                                onBack = { route.value = it },
                                onTab = { route.value = it },
                                onSearch = { route.value = Routes.Search },
                                defaultBackgroundColor = Color.White,
                                background = {},
                                miniPlayer = { Box(Modifier.fillMaxSize()) },
                                sidebar = BellSidebar(
                                    pins = emptyList(),
                                    sections = emptyList(),
                                    artwork = MusicArtworkState(sessionAvailable = false),
                                    actions = LibraryActions({ _, _ -> }, {}, { _, _ -> }, { _, _, _ -> null }),
                                    accountName = account,
                                    avatarUrl = "",
                                    navigate = { route.value = it },
                                ),
                            ) { page ->
                                Box(Modifier.fillMaxSize().testTag("test-page:$page"))
                            }
                        }
                    }
                }
            }
            try {
                // The sidebar morph needs the host and tab bounds from the first layout.
                repeat(32) { scene.render((it + 1L) * 16_666_667L).close() }
                assertEquals(
                    tablet,
                    scene.nodes().any { node -> node.layoutInfo.isPlaced && !node.boundsInRoot.isEmpty && node.hasLabel(account) },
                    "sidebar visibility at ${width}×${height}",
                )
                assertTrue(scene.nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "test-page:${Routes.Home}" })
                val target = scene.nodes().firstOrNull { node ->
                    node.layoutInfo.isPlaced && !node.boundsInRoot.isEmpty &&
                        node.hasLabelInSubtree(libraryLabel) && SemanticsActions.OnClick in node.config
                }
                val click = assertNotNull(target?.config?.getOrNull(SemanticsActions.OnClick)?.action)
                assertTrue(click())
                repeat(8) { scene.render(550_000_011L + it * 100_000_000L).close() }
                assertEquals(Routes.Library, route.value)
                assertTrue(scene.nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "test-page:${Routes.Library}" })
                assertTrue(navigation.back())
                assertEquals(Routes.Home, route.value)
            } finally {
                scene.close()
                navigation.dispatcher.dispose()
                owner.lifecycle.currentState = Lifecycle.State.DESTROYED
                model.close()
            }
        }
    }

    @Test
    fun nativeCaptionDoesNotResizeFullWindowPlayerSurface() {
        for ((width, height, scale) in listOf(Triple(390, 780, 1f), Triple(1801, 1399, 1.5f))) {
            for (captionHeight in listOf(0.dp, 42.dp)) {
                val scene = ImageComposeScene(width, height, Density(scale), LayoutDirection.Ltr) {
                    BoxWithConstraints(Modifier.fillMaxSize().testTag("player-glass")) {
                        val caption = BellDesktopCaptionInsets(topBarHeight = captionHeight)
                        BellPlayerForeground(caption.playerForegroundTop(maxHeight)) {
                            Box(Modifier.size(24.dp).testTag("player-control"))
                        }
                    }
                }
                try {
                    scene.render(16_666_667L).close()
                    val glass = scene.nodes().first { it.config.getOrNull(SemanticsProperties.TestTag) == "player-glass" }
                    val control = scene.nodes().first { it.config.getOrNull(SemanticsProperties.TestTag) == "player-control" }
                    assertEquals(width.toFloat(), glass.boundsInRoot.width)
                    assertEquals(height.toFloat(), glass.boundsInRoot.height)
                    assertEquals(0f, glass.boundsInRoot.top)
                    assertEquals((captionHeight.value * scale).toInt().toFloat(), control.boundsInRoot.top)
                } finally {
                    scene.close()
                }
            }
        }
    }

    @Test
    fun desktopOverviewKeepsStyledMetadata() {
        val result = overviewAnnotatedText("<p>  <strong>Album</strong> <i>liner notes</i>.</p>")
        assertEquals("Album liner notes.", result.text)
        assertTrue(result.spanStyles.any { it.start == 0 && it.end == 5 && it.item.fontWeight != null })
        assertTrue(result.spanStyles.any { it.start == 6 && it.end == 17 && it.item.fontStyle != null })
    }

    @Test
    fun desktopVolumeSliderAndMuteCallGainAndRestoreOnRestart() = runBlocking {
        val mute = getString(Res.string.mute)
        val unmute = getString(Res.string.unmute)
        val prefs = Preferences.userRoot().node("com/mocharealm/bell/tests/" + UUID.randomUUID())
        val gains = mutableListOf<Float>()
        val volume = DesktopAppVolume({ gains += it; true }, prefs)
        val scene = ImageComposeScene(420, 240, Density(1f), LayoutDirection.Ltr) {
            DesktopAppVolumeProvider(volume) {
                BellTheme(dark = true) {
                    val control = rememberDeviceVolume(false, {}, true)
                    if (control != null)
                        PlayerVolumeControls(control.current, control::set, control.muteAction, {}, "Test volume")
                }
            }
        }
        try {
            scene.render(16_666_667L).close()
            val slider = scene.nodes().first { it.hasLabel("Test volume") }
            assertTrue(slider.config.getOrNull(SemanticsActions.SetProgress)?.action?.invoke(.35f) == true)
            scene.render(33_333_334L).close()
            assertTrue(scene.nodes().first { it.hasLabel(mute) }.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            scene.render(50_000_001L).close()
            assertTrue(scene.nodes().any { it.hasLabel(unmute) })
            prefs.flush()
            val restarted = DesktopAppVolume({ gains += it; true }, prefs)
            assertEquals(0f, restarted.current)
            restarted.muteAction()
            assertEquals(.35f, restarted.current)
            assertEquals(listOf(1f, .35f, 0f, 0f, .35f), gains)
            assertFalse(DesktopAppVolume({ false }, prefs).available)
        } finally {
            scene.close()
            prefs.removeNode()
        }
    }

    @Test
    fun nowPlayingDoesNotHideUnsupportedDesktopVolumeAndCanRetry() = runBlocking {
        val unavailable = getString(Res.string.app_volume_unavailable)
        val retry = getString(Res.string.retry_app_volume)
        for ((width, height) in listOf(390 to 780, 1100 to 820)) {
            var supported = false
            val calls = mutableListOf<Float>()
            val prefs = Preferences.userRoot().node("com/mocharealm/bell/tests/" + UUID.randomUUID())
            val volume = DesktopAppVolume({ gain -> calls += gain; supported }, prefs)
            val scene = ImageComposeScene(width, height, Density(1f), LayoutDirection.Ltr) {
                DesktopAppVolumeProvider(volume) {
                    BellTheme(dark = true) {
                        val control = rememberDeviceVolume(false, {})
                        PlayerControlOverlay(
                            panel = PlayerPanel.Cover,
                            tabletLandscape = width >= 600,
                            tabletColumn = null,
                            hidden = 0f,
                            chromeAlpha = { 1f },
                            width = width.dp,
                            height = height.dp,
                            bottomInset = 0.dp,
                            timelineTop = (height * .68f).dp,
                            transportTop = (height * .74f).dp,
                            controlX = 0.dp,
                            controlWidth = width.dp,
                            position = remember { mutableIntStateOf(0) },
                            duration = 100_000L,
                            buffering = false,
                            paused = false,
                            seek = null,
                            onSeekChange = {},
                            onSeekFinished = {},
                            seekEnabled = true,
                            remoteStatus = null,
                            singing = false,
                            mixing = false,
                            trackKey = null,
                            volume = control?.current,
                            onVolumeChange = { control?.set(it) },
                            onMuteToggle = control?.muteAction,
                            volumeEnabled = control?.available != false,
                            onVolumeRetry = control?.retryUnavailable,
                            dragModifier = Modifier,
                            textPreviousTrack = "Previous",
                            textPlay = "Play",
                            textPause = "Pause",
                            textNextTrack = "Next",
                            textVolume = "App gain",
                            textLyrics = "Lyrics",
                            textPlaybackQueue = "Queue",
                            onPrevious = {},
                            onToggle = {},
                            onNext = {},
                            onRevealControls = {},
                            onSelectPanel = {},
                            outputMenu = { _, _ -> },
                        )
                    }
                }
            }
            try {
                scene.render(16_666_667L).close()
                val disabled = scene.nodes().first { it.hasLabel(unavailable) }
                assertTrue(disabled.layoutInfo.isPlaced && disabled.boundsInRoot.width > 30f)
                assertTrue(SemanticsProperties.Disabled in disabled.config)
                assertFalse(SemanticsActions.SetProgress in disabled.config)
                supported = true
                val retryClick = scene.nodes().first { it.hasLabel(retry) }
                assertTrue(retryClick.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                scene.render(33_333_334L).close()
                val current = scene.nodes().first { it.hasLabel("App gain") }
                assertFalse(SemanticsProperties.Disabled in current.config)
                assertTrue(current.config.getOrNull(SemanticsActions.SetProgress)?.action?.invoke(.4f) == true)
                assertEquals(.4f, calls.last())
                assertEquals(.4f, volume.current)
            } finally {
                scene.close()
                prefs.removeNode()
            }
        }
    }

    private fun ImageComposeScene.nodes(): List<SemanticsNode> {
        fun walk(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::walk)
        return semanticsOwners.flatMap { walk(it.unmergedRootSemanticsNode) }
    }

    private fun SemanticsNode.hasLabel(label: String): Boolean =
        config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
            config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true

    private fun SemanticsNode.hasLabelInSubtree(label: String): Boolean =
        hasLabel(label) || children.any { it.hasLabelInSubtree(label) }
}
