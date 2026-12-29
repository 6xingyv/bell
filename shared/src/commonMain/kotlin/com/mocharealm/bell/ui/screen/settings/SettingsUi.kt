// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.ui.composables.MusicSwipeRow
import com.mocharealm.bell.ui.composables.MusicSwipeRowActions
import com.mocharealm.bell.ui.composables.MusicSwipeRowState

enum class SettingsAlertActionRole {
    Default,
    Cancel,
    Destructive,
}

data class SettingsAlertAction(
    val label: String,
    val onClick: () -> Unit,
    val role: SettingsAlertActionRole = SettingsAlertActionRole.Default,
    val enabled: Boolean = true,
)

data class SettingsNavigationContext(
    val route: String,
    val navigate: (String) -> Unit,
)

val LocalSettingsNavigation = staticCompositionLocalOf { SettingsNavigationContext("", {}) }

@Composable
expect fun SettingsAppearance(
    dark: Boolean,
    content: @Composable () -> Unit,
)

@Composable
expect fun SettingsGroupedList(
    modifier: Modifier = Modifier,
    rowBackgrounds: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
)

@Composable
internal expect fun settingsGroupedRowBackground(
    first: Boolean,
    last: Boolean,
    showBottomSeparator: Boolean = false,
): Modifier

@Composable
expect fun SettingsListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    detail: String? = null,
    systemName: String? = null,
    leading: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    showTopSeparator: Boolean = true,
    enabled: Boolean = true,
    showDisclosure: Boolean = onClick != null && trailing == null,
    titleColor: Color = Color.Unspecified,
    titleAlignment: TextAlign = TextAlign.Start,
    multilineSubtitle: Boolean = false,
)

@Composable
internal expect fun SettingsPopupSelector(
    selected: String,
    options: Map<String, String>,
    compactOwnedWindow: Boolean = true,
    onSelected: (String) -> Unit,
)

@Composable expect fun SettingsSectionTitle(title: String, modifier: Modifier = Modifier)

@Composable expect fun SettingsTableFooter(text: String, modifier: Modifier = Modifier)

@Composable
expect fun SettingsNativeSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
)

@Composable
expect fun SettingsAlertDialog(
    onDismissRequest: () -> Unit,
    title: String,
    message: String? = null,
    visible: Boolean = true,
    buttons: List<SettingsAlertAction> = emptyList(),
    content: @Composable ColumnScope.() -> Unit = {},
)

@Composable internal expect fun SettingsAlertFields(content: @Composable ColumnScope.() -> Unit)

@Composable
internal expect fun SettingsAddressInput(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    placeholder: String,
)

@Composable
internal fun SettingsSwipeDelete(
    id: String,
    label: String,
    onDelete: () -> Unit,
    content: @Composable () -> Unit,
) {
    MusicSwipeRow(
        item = Item(id = id, name = id),
        state = MusicSwipeRowState(downloaded = true, hasManualQueue = false, canDelete = false),
        actions =
            MusicSwipeRowActions(
                playNext = {},
                playLast = {},
                download = {},
                delete = { onDelete() },
            ),
        content = content,
        deleteActionLabel = label,
        allowLeadingActions = false,
        insideGroup = true,
    )
}
