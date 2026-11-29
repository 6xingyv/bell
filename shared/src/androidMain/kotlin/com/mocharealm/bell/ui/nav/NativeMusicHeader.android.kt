// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.back
import com.mocharealm.bell.ui.composables.MusicAccent
import com.mocharealm.bell.ui.composables.MusicHeader
import com.mocharealm.bell.ui.composables.MusicText
import io.github.neoruaa.glasmio.core.defaultGlassColors
import io.github.neoruaa.glasmio.glass.GlasmioMenuAnchorState
import io.github.neoruaa.glasmio.glass.GlasmioToolbarActionStyle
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
                    // The scaffold reserves a 44dp button. Let the artwork cover that slot.
                    if (action.avatarUrl != null)
                        Box(
                            Modifier.size(24.dp)
                                .wrapContentSize(unbounded = true)
                                .requiredSize(36.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(0xFFAAC8E4), Color(0xFF7884BE))
                                    )
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            MusicText(action.avatarInitial, 19, Color.White, FontWeight.SemiBold)
                            AsyncImage(
                                action.avatarUrl,
                                action.label,
                                Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                        }
                    else
                        when (action.icon) {
                            "ellipsis" -> SfIcon(SfSymbol.Ellipsis, null)
                            "artist" -> SfIcon(SfSymbol.PersonFilled, null)
                            "playlist" -> SfIcon(SfSymbol.MusicNoteList, null)
                            "share" -> SfIcon("square.and.arrow.up", null)
                            "sort" -> SfIcon("line.3.horizontal.decrease", null)
                            else -> SfIcon(action.icon, null)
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
                                SfIcon(SfSymbol.ChevronBack, null, mirrored = true)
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
