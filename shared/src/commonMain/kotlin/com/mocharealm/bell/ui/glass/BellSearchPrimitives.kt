// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.glass

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import com.mocharealm.bell.domain.model.SearchScope

internal expect class BellSearchTransition {
    val progressState: androidx.compose.runtime.State<Float>
}

@Composable
internal expect fun BellFloatingSearch(
    active: Boolean,
    query: TextFieldValue,
    onQueryChange: (TextFieldValue) -> Unit,
    onSearch: (String) -> Unit,
    onDismiss: () -> Unit,
    placeholder: String,
    cancelLabel: String,
    backdrop: BellBackdrop,
    transition: BellSearchTransition,
    sourceBoundsInWindow: Rect?,
    results: @Composable BoxScope.(PaddingValues) -> Unit,
    content: @Composable BoxScope.() -> Unit,
)

@Composable
internal expect fun BellSearchScopes(
    items: List<Pair<SearchScope, String>>,
    selected: SearchScope,
    onSelected: (SearchScope) -> Unit,
    modifier: Modifier,
    height: Dp,
    backdrop: BellBackdrop,
)

@Composable
internal expect fun BellTabletSearchToolbar(
    query: TextFieldValue,
    onQueryChange: (TextFieldValue) -> Unit,
    onSearch: (String) -> Unit,
    cancelLabel: String,
    placeholder: String,
    modifier: Modifier,
)

@Composable
internal expect fun Modifier.bellAdaptiveContent(): Modifier

@Composable
internal expect fun BellBackdropProvider(backdrop: BellBackdrop, content: @Composable () -> Unit)

@Composable
internal expect fun BellContactCluster(
    backdrop: BellBackdrop,
    modifier: Modifier,
    content: @Composable RowScope.() -> Unit,
)

@Composable
internal expect fun BellPressableSearchMaterial(
    backdrop: BellBackdrop,
    modifier: Modifier,
    content: @Composable (BellBackdrop) -> Unit,
)
