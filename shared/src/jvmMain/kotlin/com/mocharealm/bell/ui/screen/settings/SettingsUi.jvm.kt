// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.visible
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.ui.composables.BellField
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.composables.MusicAccent
import com.mocharealm.bell.ui.composables.MusicIcon
import com.mocharealm.bell.ui.composables.MusicText

@Composable
actual fun SettingsAppearance(dark: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalMusicDark provides dark, content = content)
}

@Composable
actual fun SettingsGroupedList(
    modifier: Modifier,
    rowBackgrounds: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val dark = LocalMusicDark.current
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .then(
                if (rowBackgrounds) Modifier
                else Modifier.background(if (dark) Color(0xFF1C1C1E) else Color.White)
            ),
        content = content,
    )
}

@Composable
internal actual fun settingsGroupedRowBackground(
    first: Boolean,
    last: Boolean,
    showBottomSeparator: Boolean,
): Modifier {
    val top = if (first) 26.dp else 0.dp
    val bottom = if (last) 26.dp else 0.dp
    val dark = LocalMusicDark.current
    val background = if (dark) Color(0xFF1C1C1E) else Color.White
    val surface = Modifier.clip(RoundedCornerShape(top, top, bottom, bottom)).background(background)
    if (!showBottomSeparator) return surface

    val separator = if (dark) Color(0xFF38383A) else Color(0xFFE6E6E6)
    return surface.drawWithContent {
        drawContent()
        val inset = 16.dp.toPx()
        val strokeWidth = .5.dp.toPx()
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
    val dark = LocalMusicDark.current
    val foreground = if (dark) Color.White else Color.Black
    val secondary = if (dark) Color(0xFF98989D) else Color(0xFF8E8E93)
    Column(modifier.fillMaxWidth()) {
        if (showTopSeparator) {
            Spacer(
                Modifier.fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp)
                    .height(0.5.dp)
                    .background(if (dark) Color(0xFF38383A) else Color(0xFFE6E6E6))
            )
        }
        Row(
            Modifier.fillMaxWidth()
                .then(
                    if (multilineSubtitle && subtitle != null) Modifier.heightIn(min = 68.dp)
                    else Modifier.height(if (subtitle == null) 52.dp else 68.dp)
                )
                .then(
                    if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick)
                    else Modifier
                )
                .padding(horizontal = 16.dp, vertical = if (multilineSubtitle && subtitle != null) 10.dp else 0.dp)
                .alpha(if (enabled) 1f else .4f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.let {
                Box { it() }
                Spacer(Modifier.width(8.dp))
            }
            systemName?.let {
                MusicIcon(it, if (enabled) Color(0xFF007AFF) else secondary, 23.dp)
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                MusicText(
                    title,
                    17,
                    if (titleColor == Color.Unspecified) foreground else titleColor,
                    lines = 1,
                    align = titleAlignment,
                    modifier = Modifier.fillMaxWidth(),
                )
                subtitle?.let {
                    MusicText(it, 14, secondary, lines = if (multilineSubtitle) Int.MAX_VALUE else 1)
                }
            }
            detail?.let {
                Spacer(Modifier.width(8.dp))
                MusicText(it, 16, secondary, lines = 1, align = TextAlign.End)
            }
            trailing?.let {
                Spacer(Modifier.width(12.dp))
                it()
            }
            if (showDisclosure) {
                Spacer(Modifier.width(10.dp))
                MusicIcon("chevron", secondary.copy(alpha = .55f), 18.dp)
            }
        }
    }
}

@Composable
actual fun SettingsSectionTitle(title: String, modifier: Modifier) {
    val dark = LocalMusicDark.current
    Box(
        modifier.fillMaxWidth().height(39.dp).padding(horizontal = 16.dp).padding(bottom = 9.dp),
        contentAlignment = Alignment.BottomStart,
    ) {
        MusicText(
            title,
            17,
            if (dark) Color(0xFF98989D) else Color(0xFF8E8E93),
            androidx.compose.ui.text.font.FontWeight.SemiBold,
        )
    }
}

@Composable
actual fun SettingsTableFooter(text: String, modifier: Modifier) {
    val dark = LocalMusicDark.current
    MusicText(
        text,
        13,
        if (dark) Color(0xFF98989D) else Color(0xFF8E8E93),
        modifier =
            modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 6.dp),
        lines = 4,
    )
}

@Composable
actual fun SettingsNativeSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
) {
    Switch(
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
    if (!visible) return
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                message?.let { Text(it) }
                content()
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                buttons.forEach { button ->
                    TextButton(onClick = button.onClick, enabled = button.enabled) {
                        Text(button.label)
                    }
                }
            }
        },
    )
}

@Composable
internal actual fun SettingsAlertFields(content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
internal actual fun SettingsAddressInput(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    placeholder: String,
) {
    BellField(value.text, { onValueChange(TextFieldValue(it)) }, placeholder)
}

@Composable
internal actual fun SettingsPopupSelector(
    selected: String,
    options: Map<String, String>,
    onSelected: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }, modifier = Modifier.height(44.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MusicText(options[selected] ?: selected, 17, MusicAccent)
                MusicIcon("chevron.up.chevron.down", MusicAccent, 18.dp)
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (value, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    leadingIcon =
                        if (value == selected) ({ MusicIcon("check", MusicAccent, 18.dp) })
                        else null,
                    onClick = {
                        expanded = false
                        onSelected(value)
                    },
                )
            }
        }
    }
}
