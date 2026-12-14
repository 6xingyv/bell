// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mocharealm.bell.domain.repository.LocalStorageUsage
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.sp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.learn_more
import com.mocharealm.bell.resources.name
import com.mocharealm.bell.resources.settings_system
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.composables.MusicAccent
import com.mocharealm.bell.ui.composables.MusicIcon
import com.mocharealm.bell.ui.composables.MusicText
import com.mocharealm.bell.ui.nav.Routes
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun SettingsProfileCard(
    name: String,
    server: String,
    avatarUrl: String?,
    avatarDescription: String,
    groupColor: Color,
    foreground: Color,
    secondary: Color,
    onClick: () -> Unit,
) {
    SettingsGroupedList {
        Row(
            Modifier.fillMaxWidth()
                .height(80.dp)
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingsAvatar(name, avatarUrl, avatarDescription, 48.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                MusicText(name, 18, foreground, FontWeight.SemiBold)
                MusicText(serverLabel(server), 15, secondary, lines = 1)
            }
            MusicIcon("chevron", secondary.copy(alpha = .55f), 20.dp)
        }
    }
}

@Composable
internal fun SettingsAvatar(
    name: String,
    avatarUrl: String?,
    description: String,
    size: androidx.compose.ui.unit.Dp,
) {
    Box(
        Modifier.size(size).clip(CircleShape).background(Color(0xFF879CC4)),
        contentAlignment = Alignment.Center,
    ) {
        MusicText(name.take(1), if (size < 60.dp) 20 else 34, Color.White, FontWeight.SemiBold)
        if (avatarUrl != null) {
            AsyncImage(
                model = avatarUrl,
                contentDescription = description,
                modifier = Modifier.fillMaxSize().clip(CircleShape),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
internal fun SettingsGroup(
    @Suppress("UNUSED_PARAMETER") color: Color,
    content: @Composable ColumnScope.() -> Unit,
) {
    SettingsGroupedList(modifier = Modifier.fillMaxWidth(), content = content)
}

@Composable
internal fun SettingsSection(
    title: String,
    titleColor: Color,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        content = {
            SettingsSectionLabel(title, titleColor)
            content()
        }
    )
}

@Composable
internal fun StorageUsageCard(
    bell: String,
    total: String,
    usage: LocalStorageUsage,
    downloadedMusic: String,
    cachedStreaming: String,
    cachedArtwork: String,
    other: String,
) {
    val dark = LocalMusicDark.current
    val foreground = if (dark) Color.White else Color.Black
    val secondary = if (dark) Color(0xFF98989D) else Color(0xFF8E8E93)
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MusicText(bell, 17, foreground)
            Spacer(Modifier.weight(1f))
            MusicText(total, 17, secondary)
        }
        Spacer(Modifier.height(16.dp))
        StorageUsageBar(usage)
        Spacer(Modifier.height(10.dp))
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            StorageLegendItem(downloadedMusic, Color(0xFFFF3B30))
            StorageLegendItem(cachedStreaming, Color(0xFFFF8F1F))
            StorageLegendItem(cachedArtwork, Color(0xFFFFCC00))
            StorageLegendItem(other, Color(0xFF34C759))
        }
    }
}

@Composable
internal fun StorageUsageBar(usage: LocalStorageUsage) {
    val segments =
        listOf(
            usage.downloadedBytes to Color(0xFFFF3B30),
            usage.streamingCacheBytes to Color(0xFFFF8F1F),
            usage.artworkCacheBytes to Color(0xFFFFCC00),
            usage.otherBytes to Color(0xFF34C759),
        )
    val track = if (LocalMusicDark.current) Color(0xFF2C2C2E) else Color(0xFFE5E5EA)
    Row(Modifier.fillMaxWidth().height(22.dp).clip(RoundedCornerShape(4.dp)).background(track)) {
        segments
            .filter { it.first > 0L }
            .forEachIndexed { index, (size, color) ->
                if (index > 0) Spacer(Modifier.width(1.dp))
                Box(
                    Modifier.weight(size.toFloat().coerceAtLeast(0.001f))
                        .fillMaxHeight()
                        .background(color)
                )
            }
    }
}

@Composable
internal fun StorageLegendItem(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(4.dp))
        MusicText(
            label,
            13,
            if (LocalMusicDark.current) Color.White else Color.Black,
        )
    }
}

@Composable
internal fun SettingsNavigationRow(
    title: String,
    symbol: String?,
    tileColor: Color,
    foreground: Color,
    secondary: Color,
    value: String? = null,
    showTopSeparator: Boolean = true,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val hasTile = symbol != null && tileColor != foreground
    SettingsListRow(
        title = title,
        enabled = enabled,
        systemName = null,
        leading =
            if (symbol == null) null
            else {
                {
                    if (hasTile) {
                        SettingsIconTile(symbol, tileColor, 17.dp)
                    } else {
                        SettingsIconGlyph(symbol, foreground, 21.dp)
                    }
                }
            },
        detail = value,
        onClick = onClick,
        showTopSeparator = showTopSeparator,
        showDisclosure = true,
    )
}

@Composable
internal fun SettingsValueRow(
    title: String,
    value: String,
    @Suppress("UNUSED_PARAMETER") foreground: Color,
    @Suppress("UNUSED_PARAMETER") secondary: Color,
    @Suppress("UNUSED_PARAMETER") multiline: Boolean = false,
    disclosure: Boolean = false,
    showTopSeparator: Boolean = true,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    SettingsListRow(
        title = title,
        enabled = enabled,
        detail = value,
        onClick = onClick,
        showTopSeparator = showTopSeparator,
        showDisclosure = disclosure,
    )
}

@Composable
internal fun SettingsChoiceRow(
    title: String,
    value: String,
    options: List<Pair<String, String>>,
    @Suppress("UNUSED_PARAMETER") foreground: Color,
    @Suppress("UNUSED_PARAMETER") secondary: Color,
    preferenceKey: String,
    showTopSeparator: Boolean = true,
    enabled: Boolean = true,
) {
    val selectedLabel = options.firstOrNull { it.second == value }?.first ?: value
    val navigation = LocalSettingsNavigation.current
    SettingsListRow(
        title = title,
        enabled = enabled,
        detail = selectedLabel,
        showTopSeparator = showTopSeparator,
        onClick = {
            navigation.navigate(Routes.settingsPreference(navigation.route, preferenceKey))
        },
    )
}

@Composable
internal fun SettingsLocaleChoiceRow(
    title: String,
    value: String,
    displayLocaleTag: String,
    preferenceKey: String,
    showTopSeparator: Boolean = true,
    enabled: Boolean = true,
) {
    val system = stringResource(Res.string.settings_system)
    val selectedLabel =
        remember(value, displayLocaleTag, system) {
            if (value == "system") system else localeDisplayName(value, displayLocaleTag).localized
        }
    val navigation = LocalSettingsNavigation.current
    SettingsListRow(
        title = title,
        enabled = enabled,
        detail = selectedLabel,
        onClick = {
            navigation.navigate(Routes.settingsPreference(navigation.route, preferenceKey))
        },
        showTopSeparator = showTopSeparator,
    )
}

@Composable
internal fun SettingsToggleRow(
    title: String,
    checked: Boolean,
    @Suppress("UNUSED_PARAMETER") foreground: Color,
    @Suppress("UNUSED_PARAMETER") secondary: Color,
    subtitle: String? = null,
    showTopSeparator: Boolean = true,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    SettingsListRow(
        title = title,
        enabled = enabled,
        subtitle = subtitle,
        showTopSeparator = showTopSeparator,
        onClick = { onChange(!checked) },
        trailing = { SettingsNativeSwitch(checked, onChange, enabled = enabled) },
        showDisclosure = false,
    )
}

@Composable
internal fun SettingsActionRow(
    title: String,
    color: Color,
    showTopSeparator: Boolean = true,
    onClick: () -> Unit,
) {
    SettingsListRow(
        title = title,
        titleAlignment = androidx.compose.ui.text.style.TextAlign.Center,
        titleColor = color,
        onClick = onClick,
        showTopSeparator = showTopSeparator,
        showDisclosure = false,
    )
}

@Composable
internal fun SettingsTextActionRow(
    title: String,
    showTopSeparator: Boolean = true,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    SettingsListRow(
        title = title,
        titleColor = MusicAccent,
        onClick = onClick,
        showTopSeparator = showTopSeparator,
        enabled = enabled,
        showDisclosure = false,
    )
}

@Composable
internal fun SettingsContributorRow(
    name: String,
    role: String,
    showTopSeparator: Boolean = true,
    onClick: () -> Unit,
) {
    SettingsListRow(
        title = name,
        subtitle = role,
        onClick = onClick,
        showTopSeparator = showTopSeparator,
        showDisclosure = true,
    )
}

@Composable
internal fun SettingsAboutRow(
    title: String,
    symbol: String,
    tileColor: Color,
    showTopSeparator: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    SettingsListRow(
        title = title,
        leading = {
            SettingsIconTile(symbol, tileColor, 16.dp)
        },
        onClick = onClick,
        showTopSeparator = showTopSeparator,
        showDisclosure = onClick != null,
    )
}

@Composable
internal fun SettingsSectionLabel(title: String, @Suppress("UNUSED_PARAMETER") color: Color) {
    SettingsSectionTitle(title)
}

@Composable
internal fun SettingsDivider(@Suppress("UNUSED_PARAMETER") dark: Boolean) {
    // Platform-native list rows draw separators at the platform's inset.
}

@Composable
internal fun SettingsFooter(text: String, learnMoreUrl: String? = null) {
    if (learnMoreUrl == null) {
        SettingsTableFooter(text)
        return
    }
    val learnMore = stringResource(Res.string.learn_more)
    val link = LinkAnnotation.Url(learnMoreUrl, TextLinkStyles(style = SpanStyle(color = MusicAccent)))
    BasicText(
        buildAnnotatedString {
            appendLine(text)
            withLink(link) { append(learnMore) }
        },
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 6.dp),
        style = MaterialTheme.typography.bodyLarge.copy(
            color = if (LocalMusicDark.current) Color(0xFF98989D) else Color(0xFF8E8E93),
            fontSize = 13.sp,
            lineHeight = 18.sp,
            letterSpacing = (-0.08).sp,
        ),
    )
}

@Composable
internal fun SettingsSelectionRow(
    title: String,
    subtitle: String? = null,
    selected: Boolean,
    showTopSeparator: Boolean = true,
    showDisclosure: Boolean = false,
    modifier: Modifier = Modifier,
    multilineSubtitle: Boolean = false,
    onClick: () -> Unit,
) {
    SettingsListRow(
        title = title,
        modifier = modifier,
        subtitle = subtitle,
        multilineSubtitle = multilineSubtitle,
        showTopSeparator = showTopSeparator,
        onClick = onClick,
        showDisclosure = showDisclosure,
        trailing =
            if (selected) {
                {
                    MusicIcon("checkmark", Color(0xFF007AFF), 22.dp)
                }
            } else null,
    )
}

internal fun serverLabel(address: String): String =
    address.removePrefix("https://").removePrefix("http://").trimEnd('/')

internal fun formatStorageBytes(bytes: Long, decimalPlaces: Int = 1): String {
    val value = bytes.coerceAtLeast(0)
    val gigabyte = 1024L * 1024 * 1024
    val megabyte = 1024L * 1024
    val kilobyte = 1024L
    val (unit, suffix) =
        when {
            value >= gigabyte -> gigabyte to "GB"
            value >= megabyte -> megabyte to "MB"
            value >= kilobyte -> kilobyte to "KB"
            else -> 1L to "B"
        }
    val whole = value / unit
    if (decimalPlaces <= 0 || unit == 1L) return "$whole $suffix"
    val scale = if (decimalPlaces == 1) 10L else 100L
    val decimal = ((value % unit) * scale / unit).toString().padStart(decimalPlaces, '0')
    return "$whole.$decimal $suffix"
}
