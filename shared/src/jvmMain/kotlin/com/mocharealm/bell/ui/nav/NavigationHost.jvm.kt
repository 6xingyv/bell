// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.app_name
import com.mocharealm.bell.resources.back
import com.mocharealm.bell.resources.search
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.composables.LocalMusicGroupedPage
import com.mocharealm.bell.ui.composables.MusicHeader
import com.mocharealm.bell.ui.composables.MusicText
import com.mocharealm.bell.ui.screen.search.SearchViewModel
import org.jetbrains.compose.resources.stringResource

@Composable
actual fun MusicNavigationHost(
    route: String,
    backStack: List<String>,
    selectedTab: String,
    @Suppress("UNUSED_PARAMETER") searchModel: SearchViewModel,
    header: (String) -> MusicHeader,
    onBack: (String) -> Unit,
    onTab: (String) -> Unit,
    onSearch: () -> Unit,
    background: @Composable (String) -> Unit,
    miniPlayer: @Composable () -> Unit,
    content: @Composable (String) -> Unit,
) {
    val text_app_name = stringResource(Res.string.app_name)
    val text_back = stringResource(Res.string.back)
    val text_search = stringResource(Res.string.search)

    Box(Modifier.fillMaxSize()) {
        background(route)
        Row(Modifier.fillMaxSize()) {
            Column(
                Modifier.width(160.dp).fillMaxHeight().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MusicText(text_app_name, 24, weight = androidx.compose.ui.text.font.FontWeight.Bold)
                listOf(Routes.Home, Routes.Library).forEach { label ->
                    TextButton({ onTab(label) }) { Text(routeTitle(label)) }
                }
                TextButton(onSearch) { Text(text_search) }
                if (backStack.size > 1)
                    TextButton({ onBack(backStack[backStack.lastIndex - 1]) }) { Text(text_back) }
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                content(route)
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(20.dp)) {
                    miniPlayer()
                }
            }
        }
    }
}

@Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
actual fun MusicPage(
    title: String,
    largeTitle: Boolean,
    horizontalInset: Dp,
    underHeader: Boolean,
    refreshing: Boolean,
    onRefresh: (() -> Unit)?,
    scrollToTopKey: Any?,
    @Suppress("UNUSED_PARAMETER") alwaysShowTopBarTitle: Boolean,
    content: LazyListScope.() -> Unit,
) {
    val list = rememberLazyListState()
    LaunchedEffect(scrollToTopKey) {
        if (
            scrollToTopKey != null &&
                (list.firstVisibleItemIndex != 0 || list.firstVisibleItemScrollOffset != 0)
        )
            list.animateScrollToItem(0)
    }
    val pageList: @Composable () -> Unit = {
        LazyColumn(
            Modifier.fillMaxSize()
                .background(
                    if (LocalMusicGroupedPage.current) {
                        if (LocalMusicDark.current) Color.Black else Color(0xFFF2F2F7)
                    } else {
                        Color.Transparent
                    }
                ),
            state = list,
            contentPadding =
                PaddingValues(
                    start = horizontalInset,
                    end = horizontalInset,
                    top = if (underHeader) 0.dp else 40.dp,
                    bottom = 96.dp,
                ),
        ) {
            if (largeTitle)
                item {
                    MusicText(
                        title,
                        34,
                        if (LocalMusicDark.current) Color.White else Color.Black,
                        androidx.compose.ui.text.font.FontWeight.Bold,
                        modifier =
                            Modifier.padding(
                                horizontal = (20.dp - horizontalInset).coerceAtLeast(0.dp)
                            ),
                    )
                    Spacer(Modifier.height(20.dp))
                }
            content()
        }
    }
    if (onRefresh == null) pageList()
    else
        androidx.compose.material3.pulltorefresh.PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            pageList()
        }
}

@Composable actual fun MusicAlphabetIndex(sections: List<Pair<String, Int>>) {}
