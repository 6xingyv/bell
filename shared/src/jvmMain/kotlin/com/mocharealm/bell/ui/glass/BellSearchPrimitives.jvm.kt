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
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import com.kyant.shapes.Capsule
import io.github.neoruaa.glasmio.glass.BottomNavigationContact
import io.github.neoruaa.glasmio.glass.GlassSurface
import io.github.neoruaa.glasmio.glass.GlasmioBackdropProvider
import io.github.neoruaa.glasmio.glass.LocalBottomControlContact
import io.github.neoruaa.glasmio.glass.render.backdrops.rememberLayerBackdrop
import io.github.neoruaa.glasmio.scaffold.GlasmioFloatingSearch
import io.github.neoruaa.glasmio.scaffold.GlasmioSearchTransition
import io.github.neoruaa.glasmio.scaffold.glasmioAdaptiveContent
import io.github.neoruaa.glasmio.ui.GlasmioSearchToolbar
import io.github.neoruaa.glasmio.ui.GlasmioSegmentedControl
import io.github.neoruaa.glasmio.glass.InteractiveHighlight
import io.github.neoruaa.glasmio.glass.render.backdrops.rememberCombinedBackdrop

internal actual typealias BellSearchTransition = GlasmioSearchTransition

@Composable
internal actual fun BellFloatingSearch(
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
) {
    GlasmioFloatingSearch(
        active = active, autoFocus = true, query = query, onQueryChange = onQueryChange,
        onSearch = onSearch, onDismiss = onDismiss, placeholder = placeholder, cancelLabel = cancelLabel,
        handleBack = true, backdrop = backdrop, transition = transition,
        sourceBoundsInWindow = sourceBoundsInWindow, results = results, content = content,
    )
}

@Composable
internal actual fun BellSearchScopes(
    items: List<Pair<SearchScope, String>>,
    selected: SearchScope,
    onSelected: (SearchScope) -> Unit,
    modifier: Modifier,
    height: Dp,
    backdrop: BellBackdrop,
) {
    GlasmioSegmentedControl(items, selected, onSelected, modifier, height = height, backdrop = backdrop)
}

@Composable
internal actual fun BellTabletSearchToolbar(
    query: TextFieldValue,
    onQueryChange: (TextFieldValue) -> Unit,
    onSearch: (String) -> Unit,
    cancelLabel: String,
    placeholder: String,
    modifier: Modifier,
) {
    GlasmioSearchToolbar(query = query, onQueryChange = onQueryChange, onSearch = onSearch,
        onCancel = {}, cancelLabel = cancelLabel, placeholder = placeholder, modifier = modifier,
        autoFocus = false, morphProgress = 1f, enabled = true, showCancel = false, observeChildPress = true)
}

@Composable
internal actual fun Modifier.bellAdaptiveContent(): Modifier = glasmioAdaptiveContent()

@Composable
internal actual fun BellBackdropProvider(backdrop: BellBackdrop, content: @Composable () -> Unit) {
    GlasmioBackdropProvider(backdrop, content = content)
}

@Composable
internal actual fun BellContactCluster(backdrop: BellBackdrop, modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    BottomNavigationContact(backdrop = backdrop, modifier = modifier, joinNearbyControls = true, content = content)
}

@Composable
internal actual fun BellPressableSearchMaterial(
    backdrop: BellBackdrop,
    modifier: Modifier,
    content: @Composable (BellBackdrop) -> Unit,
) {
    val chooserGlassBackdrop = rememberLayerBackdrop()
    val scope = rememberCoroutineScope()
    val chooserPress = remember(scope) { InteractiveHighlight(scope) }
    Box(modifier.then(chooserPress.gestureModifier), contentAlignment = Alignment.Center) {
        val contact = LocalBottomControlContact.current
        val sharedMaterial = contact?.takeIf { it.surface.value != null }?.materialBackdrop
        val chooserBackdrop = rememberCombinedBackdrop(backdrop, sharedMaterial ?: chooserGlassBackdrop)
        GlassSurface(
            modifier = Modifier.matchParentSize(),
            backdrop = backdrop,
            shape = Capsule(),
            exportedBackdrop = chooserGlassBackdrop,
            pressInteraction = chooserPress,
        ) {}
        content(chooserBackdrop)
    }
}
