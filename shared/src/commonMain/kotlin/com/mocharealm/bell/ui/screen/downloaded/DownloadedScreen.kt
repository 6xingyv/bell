// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.downloaded

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.downloaded
import com.mocharealm.bell.ui.nav.Routes
import com.mocharealm.bell.ui.screen.library.LibraryActions
import com.mocharealm.bell.ui.screen.library.LibraryScreen
import com.mocharealm.bell.ui.screen.library.LibraryScreenState
import com.mocharealm.bell.ui.utils.LocalMusicOffline
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun DownloadedScreen(
    state: LibraryScreenState,
    actions: LibraryActions,
    navigate: (String) -> Unit,
) {
    CompositionLocalProvider(LocalMusicOffline provides true) {
        LibraryScreen(
            state,
            actions,
            { navigate(Routes.downloaded(it)) },
            title = stringResource(Res.string.downloaded),
            showDownloadedEntry = false,
            preserveLatestGridCellSize = true,
        )
    }
}
