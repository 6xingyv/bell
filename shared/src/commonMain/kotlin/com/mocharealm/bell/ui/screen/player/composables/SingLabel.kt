// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.composables

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.sing
import com.mocharealm.bell.ui.utils.musicTextStyle
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun SingLabel() {
    val sweep = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        sweep.animateTo(1f, tween(950, delayMillis = 1100, easing = LinearEasing))
    }
    val t = sweep.value
    val brush =
        remember(t) {
            fun tint(x: Float) =
                Color.White.copy(alpha = .34f + .66f * ((t * 1.9f - x) / .9f).coerceIn(0f, 1f))
            Brush.horizontalGradient(List(9) { tint(it / 8f) })
        }
    GlowingTimelineLabel(stringResource(Res.string.sing), brush, t)
}

@Composable
internal fun GlowingTimelineLabel(label: String, brush: Brush, glow: Float) {
    val radius = with(LocalDensity.current) { 5.dp.toPx() }
    BasicText(
        label,
        modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
        style =
            TextStyle(
                    brush = brush,
                    fontFamily = MaterialTheme.typography.bodyLarge.fontFamily,
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    shadow = Shadow(color = Color.White.copy(alpha = glow * .8f), blurRadius = radius),
                )
                .musicTextStyle(),
        maxLines = 1,
    )
}
