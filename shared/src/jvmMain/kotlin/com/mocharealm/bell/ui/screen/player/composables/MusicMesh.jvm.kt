// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.composables

import org.jetbrains.skia.Image
import org.jetbrains.skia.RuntimeShaderBuilder

internal class DesktopMeshAlbum(
    val builder: RuntimeShaderBuilder,
    val image: Image,
    val positions: FloatArray,
    val uv: FloatArray,
    val indices: ShortArray,
)
