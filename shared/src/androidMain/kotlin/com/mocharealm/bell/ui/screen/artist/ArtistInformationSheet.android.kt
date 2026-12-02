// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.artist

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.close
import com.mocharealm.bell.ui.composables.MusicAccent
import com.mocharealm.bell.ui.composables.MusicIcon
import io.github.neoruaa.glasmio.core.LocalGlassColors
import io.github.neoruaa.glasmio.core.defaultGlassColors
import io.github.neoruaa.glasmio.scaffold.rememberGlasmioHeaderScrollEdge
import io.github.neoruaa.glasmio.ui.GlasmioBottomSheet
import io.github.neoruaa.glasmio.ui.GlasmioSheetToolbarButton
import io.github.neoruaa.glasmio.ui.LocalGlasmioSheetContentPadding
import org.jetbrains.compose.resources.stringResource

@Composable
internal actual fun ArtistInformationModal(
    title: String,
    background: Color,
    list: LazyListState,
    visible: Boolean,
    dismiss: () -> Unit,
    content: @Composable (PaddingValues) -> Unit,
) {
    val colors = defaultGlassColors(true, MusicAccent)
    val close = stringResource(Res.string.close)
    CompositionLocalProvider(LocalGlassColors provides colors) {
        GlasmioBottomSheet(
            onDismissRequest = dismiss,
            visible = visible,
            title = title,
            topBarBlurProgress = rememberGlasmioHeaderScrollEdge(list),
            contentBackground = { Box(Modifier.fillMaxSize().background(background)) },
            topBar = {
                Box(Modifier.fillMaxWidth().padding(start = 16.dp, bottom = 8.dp)) {
                    GlasmioSheetToolbarButton(onClick = dismiss) {
                        MusicIcon("xmark", Color.White, 22.dp, description = close)
                    }
                }
            },
        ) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                content(LocalGlasmioSheetContentPadding.current)
            }
        }
    }
}
