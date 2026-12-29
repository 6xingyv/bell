// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import android.graphics.ColorSpace
import android.graphics.RuntimeShader
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas

internal actual fun settingsIconTileShader(top: Color, bottom: Color, height: Float): Shader {
    val displayP3 = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
    fun Color.packed() = android.graphics.Color.pack(red, green, blue, alpha, displayP3)
    return RuntimeShader(SettingsIconTileShaderSource).apply {
        setColorUniform("topColor", top.packed())
        setColorUniform("bottomColor", bottom.packed())
        setFloatUniform("height", height.coerceAtLeast(1f))
    }
}

internal actual fun DrawScope.settingsIconRuntimeShaderSupported(): Boolean =
    drawContext.canvas.nativeCanvas.isHardwareAccelerated
