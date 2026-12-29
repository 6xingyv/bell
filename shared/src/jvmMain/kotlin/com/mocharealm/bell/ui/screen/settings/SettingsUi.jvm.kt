// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.composables.MusicAccent
import io.github.neoruaa.glasmio.core.LocalGlassColors
import io.github.neoruaa.glasmio.core.LocalGroupedListBackgroundAlpha
import io.github.neoruaa.glasmio.core.defaultGlassColors
import io.github.neoruaa.glasmio.icons.LocalSfComposeMediumSymbols
import io.github.neoruaa.glasmio.ui.GlasmioAlertButtonRole
import io.github.neoruaa.glasmio.ui.GlasmioAlertButtonSpec as NativeAlertButton
import io.github.neoruaa.glasmio.ui.GlasmioAlertDialog
import io.github.neoruaa.glasmio.ui.GlasmioAlertFieldGroup
import io.github.neoruaa.glasmio.ui.GlasmioAlertTextField
import io.github.neoruaa.glasmio.ui.GlasmioGroupedList
import io.github.neoruaa.glasmio.ui.GlasmioGroupedTableFooter
import io.github.neoruaa.glasmio.ui.GlasmioListRow
import io.github.neoruaa.glasmio.ui.GlasmioPopUpButton
import io.github.neoruaa.glasmio.ui.LocalGlasmioPreferCompactOwnedSelector
import io.github.neoruaa.glasmio.ui.GlasmioSectionTitle
import io.github.neoruaa.glasmio.ui.GlasmioSwitch
import io.github.neoruaa.glasmio.ui.glasmioGroupedListClip
import io.github.neoruaa.glasmio.ui.glasmioGroupedListRowBackground

@Composable
actual fun SettingsAppearance(dark: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalGlassColors provides defaultGlassColors(dark, MusicAccent),
        LocalMusicDark provides dark,
        LocalGroupedListBackgroundAlpha provides 1f,
        LocalSfComposeMediumSymbols provides true,
        content = content,
    )
}

@Composable
actual fun SettingsGroupedList(
    modifier: Modifier,
    rowBackgrounds: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    GlasmioGroupedList(
        modifier = if (rowBackgrounds) modifier.glasmioGroupedListClip() else modifier,
        framed = !rowBackgrounds,
        content = content,
    )
}

@Composable
internal actual fun settingsGroupedRowBackground(
    first: Boolean,
    last: Boolean,
    showBottomSeparator: Boolean,
): Modifier {
    val surface = Modifier.glasmioGroupedListRowBackground(first, last)
    if (!showBottomSeparator) return surface

    val separator = LocalGlassColors.current.separator
    return surface.drawWithContent {
        drawContent()
        val inset = 16.dp.toPx()
        val strokeWidth = 1.dp.toPx()
        val y = size.height - strokeWidth / 2f
        drawLine(separator, Offset(inset, y), Offset(size.width - inset, y), strokeWidth)
    }
}

@Composable
actual fun SettingsListRow(
    title: String,
    modifier: Modifier,
    subtitle: String?,
    detail: String?,
    systemName: String?,
    leading: (@Composable () -> Unit)?,
    onClick: (() -> Unit)?,
    trailing: (@Composable () -> Unit)?,
    showTopSeparator: Boolean,
    enabled: Boolean,
    showDisclosure: Boolean,
    titleColor: Color,
    titleAlignment: TextAlign,
    multilineSubtitle: Boolean,
) {
    GlasmioListRow(
        title = title,
        modifier = modifier,
        subtitle = subtitle,
        detail = detail,
        systemName = systemName,
        leading = leading,
        onClick = onClick,
        trailing = trailing,
        showTopSeparator = showTopSeparator,
        enabled = enabled,
        showDisclosure = showDisclosure,
        titleColor = titleColor,
        titleAlignment = titleAlignment,
        multilineSubtitle = multilineSubtitle,
    )
}

@Composable
actual fun SettingsSectionTitle(title: String, modifier: Modifier) {
    GlasmioSectionTitle(title, modifier)
}

@Composable
actual fun SettingsTableFooter(text: String, modifier: Modifier) {
    GlasmioGroupedTableFooter(text, modifier)
}

@Composable
actual fun SettingsNativeSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
) {
    GlasmioSwitch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
    )
}

@Composable
actual fun SettingsAlertDialog(
    onDismissRequest: () -> Unit,
    title: String,
    message: String?,
    visible: Boolean,
    buttons: List<SettingsAlertAction>,
    content: @Composable ColumnScope.() -> Unit,
) {
    GlasmioAlertDialog(
        onDismissRequest = onDismissRequest,
        title = title,
        message = message,
        visible = visible,
        buttons =
            buttons.map { button ->
                NativeAlertButton(
                    label = button.label,
                    onClick = button.onClick,
                    enabled = button.enabled,
                    role =
                        when (button.role) {
                            SettingsAlertActionRole.Default -> GlasmioAlertButtonRole.Default
                            SettingsAlertActionRole.Cancel -> GlasmioAlertButtonRole.Cancel
                            SettingsAlertActionRole.Destructive ->
                                GlasmioAlertButtonRole.Destructive
                        },
                )
            },
        content = content,
    )
}

@Composable
internal actual fun SettingsAlertFields(content: @Composable ColumnScope.() -> Unit) {
    GlasmioAlertFieldGroup(content = content)
}

@Composable
internal actual fun SettingsAddressInput(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    placeholder: String,
) {
    GlasmioAlertTextField(
        value,
        onValueChange,
        placeholder,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
    )
}

@Composable
internal actual fun SettingsPopupSelector(
    selected: String,
    options: Map<String, String>,
    compactOwnedWindow: Boolean,
    onSelected: (String) -> Unit,
) {
    val selector: @Composable () -> Unit = {
        GlasmioPopUpButton(
            selected = selected,
            items = options.keys.toList(),
            onSelected = onSelected,
            label = { options[it] ?: it },
        )
    }
    if (compactOwnedWindow) {
        CompositionLocalProvider(LocalGlasmioPreferCompactOwnedSelector provides true, content = selector)
    } else selector()
}
