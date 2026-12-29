// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.back
import com.mocharealm.bell.ui.composables.MusicAccent
import com.mocharealm.bell.ui.composables.MusicHeader
import io.github.neoruaa.glasmio.core.defaultGlassColors
import io.github.neoruaa.glasmio.glass.GlasmioMenuAnchorState
import io.github.neoruaa.glasmio.glass.GlasmioToolbarActionStyle
import io.github.neoruaa.glasmio.icons.LocalSfComposeMediumSymbols
import io.github.neoruaa.glasmio.icons.SfIcon
import io.github.neoruaa.glasmio.icons.SfSymbol
import io.github.neoruaa.glasmio.scaffold.GlasmioHeaderAction
import io.github.neoruaa.glasmio.scaffold.GlasmioHeaderGroup
import io.github.neoruaa.glasmio.scaffold.GlasmioHeaderSpec
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun nativeMusicHeaderSpec(
    name: String,
    spec: MusicHeader,
    page: NativeMusicEntry,
    searchFocused: Boolean,
    tabletMode: Boolean,
    onBack: () -> Unit,
): GlasmioHeaderSpec {
    val backLabel = stringResource(Res.string.back)
    val settings = name == Routes.Settings || name.startsWith("${Routes.Settings}/")
    val actions =
        spec.actions.map { action ->
            val menu =
                if (action.menu.isNotEmpty()) {
                    val holder =
                        page.menus.getOrPut(action.id) {
                            NativeMusicMenu(GlasmioMenuAnchorState())
                        }
                    holder.items = action.menu
                    holder.dark = spec.dark
                    holder
                } else null
            action to
                GlasmioHeaderAction(
                    action.id,
                    action.icon,
                    action.label,
                    onClick = {
                        if (menu != null) menu.expanded = true else action.action()
                    },
                    menuAnchor = menu?.anchor,
                ) {
                    if (settings) {
                        CompositionLocalProvider(LocalSfComposeMediumSymbols provides true) {
                            MusicHeaderArtwork(action.avatarUrl, action.avatarInitial, action.label, action.icon)
                        }
                    } else {
                        MusicHeaderArtwork(action.avatarUrl, action.avatarInitial, action.label, action.icon)
                    }
                }
        }

    return GlasmioHeaderSpec(
        title = if (name == Routes.Search && (searchFocused || tabletMode)) "" else spec.title,
        leading =
            if (spec.root || name == Routes.Search) emptyList()
            else
                listOf(
                    GlasmioHeaderGroup(
                        "navigation",
                        listOf(
                            GlasmioHeaderAction(
                                "back",
                                "chevron.backward",
                                backLabel,
                                onBack,
                            ) {
                                if (settings) {
                                    SfIcon(SfSymbol.ChevronBack, null, mirrored = true, fontFeatureSettings = "")
                                } else {
                                    SfIcon(SfSymbol.ChevronBack, null, mirrored = true)
                                }
                            }
                        ),
                    )
                ),
        trailing =
            if (name == Routes.Search && (searchFocused || tabletMode)) emptyList()
            else
                actions
                    .groupBy { it.first.group }
                    .map { (group, values) ->
                        GlasmioHeaderGroup(
                            group,
                            values.map { it.second },
                            if (group == "account") GlasmioToolbarActionStyle.Separated
                            else GlasmioToolbarActionStyle.Merged,
                        )
                    },
        scrollState = page.scroll,
        colors = defaultGlassColors(spec.dark, MusicAccent),
    )
}

@Composable
internal actual fun BellHeaderIcon(icon: String) {
    when (icon) {
        "ellipsis" -> SfIcon(SfSymbol.Ellipsis, null)
        "artist" -> SfIcon(SfSymbol.PersonFilled, null)
        "playlist" -> SfIcon(SfSymbol.MusicNoteList, null)
        "share" -> SfIcon("square.and.arrow.up", null)
        "sort" -> SfIcon("line.3.horizontal.decrease", null)
        else -> SfIcon(icon, null)
    }
}
