// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.artist

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.close
import com.mocharealm.bell.ui.composables.IconTouch
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal actual fun ArtistInformationModal(
    title: String,
    background: Color,
    list: LazyListState,
    visible: Boolean,
    dismiss: () -> Unit,
    content: @Composable (PaddingValues) -> Unit,
) {
    if (!visible) return
    ModalBottomSheet(onDismissRequest = dismiss, containerColor = background, dragHandle = null) {
        Box(Modifier.fillMaxWidth().fillMaxHeight(.94f)) {
            content(PaddingValues())
            IconTouch(
                "xmark",
                stringResource(Res.string.close),
                dismiss,
                color = Color.White,
                iconSize = 22.dp,
                modifier = Modifier.align(Alignment.TopStart)
                    .padding(16.dp)
                    .background(Color.Black.copy(alpha = .32f), CircleShape),
            )
        }
    }
}
