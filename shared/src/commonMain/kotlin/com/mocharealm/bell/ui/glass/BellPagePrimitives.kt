// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.glass

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle

internal expect class BellMenuAnchor {
    fun release()
}

internal expect fun bellPageEdgeTintValues(color: Color): Array<androidx.compose.runtime.ProvidedValue<*>>
internal expect class BellHeaderScrollState
internal expect fun bellHeaderScroll(titleCollapse: () -> Float, edgeProgress: () -> Float): BellHeaderScrollState

@Composable
internal expect fun bellHeaderCollapse(state: LazyListState): State<Float>

@Composable
internal expect fun bellHeaderEdge(state: LazyListState): State<Float>

@Composable
internal expect fun bellNativeLargeTitle(): TextStyle

@Composable
internal expect fun BellPageBody(
    contentPadding: PaddingValues,
    modifier: Modifier,
    backgroundColor: Color,
    topBarBlurProgress: () -> Float,
    background: (@Composable BoxScope.() -> Unit)?,
    content: @Composable BoxScope.(PaddingValues) -> Unit,
)

@Composable
internal expect fun BellPageRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier,
    indicatorPadding: PaddingValues,
    content: @Composable BoxScope.() -> Unit,
)
