// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.back

import io.github.neoruaa.glasmio.core.LocalGlassColors
import io.github.neoruaa.glasmio.core.defaultGlassColors
import io.github.neoruaa.glasmio.scaffold.GlasmioPinnedListPage
import io.github.neoruaa.glasmio.ui.GlasmioButton
import io.github.neoruaa.glasmio.ui.GlasmioGroupedList
import io.github.neoruaa.glasmio.ui.GlasmioListRow
import io.github.neoruaa.glasmio.ui.GlasmioSlider
import io.github.neoruaa.glasmio.ui.GlasmioTextField
import org.jetbrains.compose.resources.stringResource

@Composable
actual fun BellPage(title: String, back: (() -> Unit)?, content: LazyListScope.() -> Unit) {
    GlasmioPinnedListPage(
        title,
        bottomPadding = bellFormBottomPadding(),
        onNavigateBack = back,
        navigateBackContentDescription = stringResource(Res.string.back),
        content = content,
    )
}

@Composable
actual fun BellButton(label: String, onClick: () -> Unit, modifier: Modifier, enabled: Boolean) {
    GlasmioButton(onClick, modifier, enabled = enabled) { androidx.compose.material3.Text(label) }
}

@Composable
actual fun BellField(
    value: String,
    change: (String) -> Unit,
    hint: String,
    secret: Boolean,
    onFocusChanged: (Boolean) -> Unit,
    onDone: (() -> Unit)?,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    GlasmioTextField(
        value,
        change,
        modifier = Modifier.onFocusChanged { onFocusChanged(it.isFocused) },
        placeholder = hint,
        keyboardOptions =
            if (onDone != null) KeyboardOptions(imeAction = ImeAction.Done)
            else KeyboardOptions.Default,
        keyboardActions =
            KeyboardActions(
                onDone = {
                    onDone?.invoke()
                    if (onDone != null) keyboard?.hide()
                }
            ),
        visualTransformation =
            if (secret) PasswordVisualTransformation() else VisualTransformation.None,
    )
}

@Composable
actual fun BellSlider(
    value: Float,
    change: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float>,
    finished: () -> Unit,
) {
    GlasmioSlider(
        value,
        change,
        Modifier.fillMaxWidth(),
        valueRange = range,
        onValueChangeFinished = finished,
    )
}

@Composable
actual fun BellGroup(content: @Composable ColumnScope.() -> Unit) {
    GlasmioGroupedList(content = content)
}

@Composable
actual fun BellRow(
    title: String,
    subtitle: String?,
    onClick: (() -> Unit)?,
    leading: @Composable (() -> Unit)?,
    trailing: @Composable (() -> Unit)?,
    showTopSeparator: Boolean,
    enabled: Boolean,
) {
    GlasmioListRow(
        title,
        subtitle = subtitle,
        onClick = onClick,
        leading = leading,
        trailing = trailing,
        showTopSeparator = showTopSeparator,
        enabled = enabled,
    )
}

@Composable
actual fun MusicSearchFieldGroup(content: @Composable () -> Unit) {
    val colors = defaultGlassColors(LocalMusicDark.current, MusicAccent)
    CompositionLocalProvider(
        LocalGlassColors provides colors.copy(elevatedBackground = colors.groupedBackground),
        content = content,
    )
}
