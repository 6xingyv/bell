// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.search
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.composables.LocalMusicGridColumns
import com.mocharealm.bell.ui.composables.LocalMusicNativeSearch
import com.mocharealm.bell.ui.composables.LocalMusicSearchFocusChange
import com.mocharealm.bell.ui.composables.LocalMusicSearchFocused
import com.mocharealm.bell.ui.composables.LocalMusicSearchQuery
import com.mocharealm.bell.ui.composables.LocalMusicTabletMode
import com.mocharealm.bell.ui.composables.MusicAccent
import com.mocharealm.bell.ui.composables.MusicHeader
import com.mocharealm.bell.ui.composables.MusicNativeMenu
import com.mocharealm.bell.ui.composables.NativeMusicPlayerBackdrop
import com.mocharealm.bell.ui.glass.BellBackdropProvider
import com.mocharealm.bell.ui.glass.LocalBellGlassColors
import com.mocharealm.bell.ui.glass.bellAdaptiveContent
import com.mocharealm.bell.ui.glass.bellGlassColors
import com.mocharealm.bell.ui.glass.bellPageEdgeTintValues
import com.mocharealm.bell.ui.screen.search.SearchViewModel
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun MusicNavigationHost(
    route: String,
    backStack: List<String>,
    selectedTab: String,
    searchModel: SearchViewModel,
    header: (String) -> MusicHeader,
    onBack: (String) -> Unit,
    onTab: (String) -> Unit,
    onSearch: () -> Unit,
    defaultBackgroundColor: Color,
    background: @Composable (String) -> Unit,
    miniPlayer: @Composable () -> Unit,
    sidebar: BellSidebar,
    content: @Composable (String) -> Unit,
) {
    val searchLabel = stringResource(Res.string.search)
    val artworkNavigation = LocalArtworkNavigation.current
    val screenCorners = playerWindowCorners()
    val cardHistory = remember { BellCardNavigation(backStack) }
    fun cardContainer(key: Any?) = bellAlbumContainer(key) { albumId ->
        artworkNavigation?.origins?.get(albumId)?.token
    }
    LaunchedEffect(backStack) { cardHistory.update(backStack, ::cardContainer) }
    val entries = remember { mutableMapOf<String, NativeMusicEntry>() }
    DisposableEffect(entries) {
        onDispose {
            entries.values.forEach { page -> page.menus.values.forEach { it.anchor.release() } }
        }
    }
    fun entry(key: String) = entries.getOrPut(key) { NativeMusicEntry() }
    val currentBack by rememberUpdatedState(onBack)
    val active = backStack.lastOrNull() ?: route
    val tabletMode = bellUsesTabletNavigation()
    val chrome = rememberNavigationChrome(active, tabletMode, entry(active).list, active != Routes.Search)
    val topTabs = chrome.topTabs
    val sidebarVisible = chrome.sidebarVisible
    val transition by remember(chrome) {
        derivedStateOf { chrome.transitionId to chrome.idle }
    }
    val back = remember { BellNavigationBack() }
    fun goBack() {
        back.request(backStack, chrome.transitionId)?.let(currentBack)
    }
    LaunchedEffect(transition) {
        back.onTransition(transition.first, transition.second)
    }
    LaunchedEffect(route, back.pendingTarget) { back.onRoute(route) }
    val desktopChrome = LocalBellDesktopSidebarMaterial.current
    val inheritedCaption = LocalBellDesktopCaptionInsets.current
    val playerMotion = LocalPlayerMotion.current
    val appWindowControlsVisible by remember(playerMotion) {
        derivedStateOf { playerMotion == null || playerMotion.progress < 1f }
    }
    val captionInsets = when {
        inheritedCaption.onAppWindowControlBounds != null ->
            if (appWindowControlsVisible) inheritedCaption
            else inheritedCaption.copy(onAppWindowControlBounds = null)
        sidebarVisible -> inheritedCaption
        else -> BellDesktopCaptionInsets()
    }
    val publishSidebarVisibility = desktopChrome.onSidebarVisibleChanged
    LaunchedEffect(sidebarVisible, publishSidebarVisibility) { publishSidebarVisibility(sidebarVisible) }
    DisposableEffect(publishSidebarVisibility) {
        onDispose { publishSidebarVisibility(false) }
    }
    fun pageHeader(route: String): MusicHeader {
        val spec = header(route)
        return if (sidebarVisible)
            spec.copy(actions = spec.actions.filterNot { it.id == "account" })
        else spec
    }
    val activeHeader = pageHeader(active)
    var sidebarEditing by remember { mutableStateOf(false) }
    val sharedBackdrop = chrome.sharedBackdrop
    val playerBackdrop = LocalMusicPlayerBackdropHost.current
    val livePlayerBackdrop = remember(chrome.playerBackdrop) { NativeMusicPlayerBackdrop(chrome.playerBackdrop) }
    SideEffect {
        livePlayerBackdrop.dark = activeHeader.dark
        playerBackdrop?.source = livePlayerBackdrop
    }
    var pageSharedScope by remember { mutableStateOf<SharedTransitionScope?>(null) }
    val direction = LocalLayoutDirection.current
    val selected = if (active == Routes.Search) searchLabel else selectedTab
    val searchState by searchModel.state.collectAsState()
    var searchQuery by remember(searchModel) { mutableStateOf(TextFieldValue(searchState.query)) }
    var searchBounds by remember { mutableStateOf<Rect?>(null) }
    var searchEditing by remember { mutableStateOf(false) }
    var searchEntryCompact by remember { mutableFloatStateOf(0f) }
    val searchFocused = active == Routes.Search && searchEditing
    LaunchedEffect(active) {
        traceBellUi({ "Bell.Route.${active.substringBefore(':')}" }) {}
        if (active in rootPages && active != Routes.Search) {
            searchEditing = false
            searchQuery = TextFieldValue()
            searchModel.search("")
        }
    }
    val searching = searchFocused && !tabletMode
    val searchTransition = rememberBellSearchTransition(searching)
    val landingTransition = rememberBellSearchTransition(active == Routes.Search)
    fun openSearchPage() {
        searchEntryCompact = chrome.compactProgress.value
        onSearch()
    }
    val voice = rememberBellVoiceSearch {
        searchQuery = TextFieldValue(it)
        searchEditing = true
        searchModel.search(it)
    }
    val tabs = bellNavigationTabs(selectedTab, active != Routes.Search)
    // The scene capture already contains the composited app planes. The
    // private wallpaper is only the optical underlay behind their coverage,
    // including when opaque Settings or artwork is the topmost app plane.
    val sidebarUsesPrivateOptics = LocalBellDefaultWindowBackdrop.current
    BellDesktopNavigationChrome(
        captionInsets,
        sidebarVisible && desktopChrome.active,
        sidebarUsesPrivateOptics,
    ) {
        chrome.AdaptiveScaffold(
            sidebar = {
                BellTabletSidebar(
                    sidebar = sidebar,
                    active = active,
                    visible = sidebarVisible,
                    onSearch = ::openSearchPage,
                    onTab = onTab,
                    onClose = chrome::toggleSidebar,
                    onEditingChange = { sidebarEditing = it },
                )
            },
            overlay = {
                if (topTabs) {
                    val dark = activeHeader.dark
                    CompositionLocalProvider(
                        LocalBellGlassColors provides bellGlassColors(dark, MusicAccent),
                        LocalMusicDark provides dark,
                    ) {
                        BellBackdropProvider(sharedBackdrop) {
                            val dockModifier =
                                Modifier.align(Alignment.BottomCenter)
                                    .then(
                                        if (tabletMode) Modifier.bellAdaptiveContent() else Modifier
                                    )
                                    .then(
                                        if (tabletMode) Modifier.fillMaxWidth(.8f).widthIn(max = 560.dp)
                                        else Modifier.fillMaxWidth()
                                    )
                                    .padding(horizontal = 20.dp)
                                    .padding(bottom = 8.dp)
                                    .bellNavigationScrollHint(chrome.scrollHintProgress)
                                    .navigationBarsPadding()
                            Box(dockModifier) { miniPlayer() }
                        }
                    }
                }
            },
        ) {
            NativeMusicSearchSurface(
                activeRoute = active,
                tabletMode = tabletMode,
                topTabs = topTabs,
                searchFocused = searchFocused,
                searchState = searchState,
                searchModel = searchModel,
                searchQuery = searchQuery,
                onSearchQueryChange = {
                    searchQuery = it
                    searchModel.search(it.text)
                },
                onSearchEditingChange = { searchEditing = it },
                searchTransition = searchTransition,
                sourceBoundsInWindow = searchBounds,
                navigationBackdrop = sharedBackdrop,
                pageSharedScope = pageSharedScope,
                searchAnimation = entry(Routes.Search).animation,
                tabletDark = activeHeader.dark,
            ) {
                Box(Modifier.fillMaxSize().nestedScroll(chrome.nestedScrollConnection)) {
                    chrome.NavigationScaffold(
                        tabs, selected, searchLabel, tabletMode, searchFocused,
                        header = { name -> if (name == active) activeHeader else pageHeader(name) },
                        entry = ::entry,
                        onBack = ::goBack,
                        onTab = onTab,
                        onSearch = ::openSearchPage,
                        onSearchBounds = { searchBounds = it },
                    ) { padding ->
                        // Keep the lifted page surfaces inside the content plane. Header,
                        // dock and menus remain above them and sample the moving page.
                        SharedTransitionLayout(Modifier.fillMaxSize().bellUiTrace("Navigation")) {
                            val pageScope = this
                            SideEffect { pageSharedScope = pageScope }
                            CompositionLocalProvider(
                                LocalMusicSharedScope provides pageScope,
                                LocalNativeMusicPadding provides padding,
                                LocalMusicTabletMode provides tabletMode,
                            ) {
                                chrome.Display(
                                    backStack, ::goBack,
                                    cardChange = { from, to -> cardHistory.changes(from, to, ::cardContainer) },
                                ) { key, animation ->
                                    val tabletMode = LocalMusicTabletMode.current
                                    val spec =
                                        if (key == active) activeHeader else pageHeader(key)
                                    entry(key).animation = animation
                                    val usesDefaultBackground =
                                        !key.startsWith("album:") &&
                                            !key.startsWith("credits:") &&
                                            !Routes.isFavoriteSongs(key) &&
                                            key != Routes.Settings &&
                                            !key.startsWith(Routes.Settings + "/")
                                    val edgeTint = if (usesDefaultBackground &&
                                        LocalBellDefaultWindowBackdrop.current
                                    ) defaultBackgroundColor else Color.Unspecified
                                    CompositionLocalProvider(
                                        *bellPageEdgeTintValues(edgeTint),
                                        LocalMusicAnimatedScope provides animation,
                                        LocalNativeMusicEntry provides entry(key),
                                        LocalMusicDark provides spec.dark,
                                        LocalMusicNativeSearch provides
                                            !(tabletMode && key == Routes.Search),
                                        LocalNativeMusicPadding provides
                                            if (tabletMode && topTabs && key == Routes.Search)
                                                PaddingValues(
                                                    start =
                                                        padding.calculateStartPadding(
                                                            direction
                                                        ),
                                                    top = padding.calculateTopPadding() + 56.dp,
                                                    end =
                                                        padding.calculateEndPadding(direction),
                                                    bottom = padding.calculateBottomPadding(),
                                                )
                                            else padding,
                                        LocalMusicSearchFocused provides
                                            (key == Routes.Search && searchFocused),
                                        LocalMusicSearchFocusChange provides
                                            { focused ->
                                                if (active == Routes.Search)
                                                    searchEditing = focused
                                            },
                                        LocalMusicSearchQuery provides searchQuery.text,
                                        LocalNativeMusicBackground provides
                                            {
                                                background(key)
                                            },
                                        LocalNativeMusicBottom provides
                                            (WindowInsets.navigationBars
                                                .asPaddingValues()
                                                .calculateBottomPadding() +
                                                if (topTabs) 80.dp else 150.dp),
                                    ) {
                                        val containerKey = cardContainer(key)
                                        BellPageBackdrop(
                                            Modifier.fillMaxSize()
                                                .bellUiTrace("Page.${key.substringBefore(':')}")
                                                .then(
                                                    musicSharedContainer(
                                                        containerKey,
                                                        screenCorners,
                                                        isDestination = true,
                                                    )
                                                ),
                                            sampledContent = { background(key) },
                                            overlayContent = {
                                                BoxWithConstraints(
                                                    Modifier.fillMaxSize()
                                                        .bellAdaptiveContent()
                                                ) {
                                                    val gridColumns = bellMusicGridColumns(maxWidth)
                                                    CompositionLocalProvider(
                                                        LocalMusicGridColumns provides
                                                            gridColumns
                                                    ) {
                                                        content(key)
                                                        BellPageTitle(key)
                                                    }
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (!topTabs) {
                        val dark = activeHeader.dark
                        CompositionLocalProvider(
                            LocalBellGlassColors provides bellGlassColors(dark, MusicAccent),
                            LocalMusicDark provides dark,
                        ) {
                            BellBackdropProvider(sharedBackdrop) {
                                val dockModifier =
                                    Modifier.align(Alignment.BottomCenter)
                                        .padding(horizontal = 20.dp)
                                        .padding(bottom = 8.dp)
                                        .bellNavigationScrollHint(chrome.scrollHintProgress)
                                        .navigationBarsPadding()
                                MusicBottomDock(
                                    tabs,
                                    selectedTab,
                                    chrome.compactProgress,
                                    landingTransition.progressState,
                                    searchEntryCompact,
                                    searchPage = active == Routes.Search,
                                    searchEditing = searchFocused,
                                    focusTransition = searchTransition.progressState,
                                    onFocusSearch = { searchEditing = true },
                                    onSearchPage = ::openSearchPage,
                                    onReturnFromSearch = { goBack() },
                                    onTab = onTab,
                                    onExpand = chrome::expand,
                                    onSearchBounds = { searchBounds = it },
                                    backdrop = sharedBackdrop,
                                    modifier = dockModifier,
                                    onVoice = voice,
                                    miniPlayer = miniPlayer,
                                )
                            }
                        }
                    }
                    entries.values
                        .flatMap { it.menus.values }
                        .forEach { menu ->
                            key(menu) {
                                if (menu.expanded) {
                                    CompositionLocalProvider(
                                        LocalBellGlassColors provides
                                            bellGlassColors(menu.dark, MusicAccent),
                                        LocalMusicDark provides menu.dark,
                                    ) {
                                        MusicNativeMenu(
                                            menu.items,
                                            menu.anchor,
                                            chrome.navigationBackdrop,
                                        ) {
                                            menu.expanded = false
                                        }
                                    }
                                }
                            }
                        }
                }
            }
            if (sidebarVisible && sidebarEditing) {
                Box(
                    Modifier.fillMaxSize()
                        .bellAdaptiveContent()
                        .background(Color.Black.copy(alpha = .22f))
                        .clickable(interactionSource = null, indication = null, onClick = {})
                        .clearAndSetSemantics {}
                )
            }
        }
    }
}
