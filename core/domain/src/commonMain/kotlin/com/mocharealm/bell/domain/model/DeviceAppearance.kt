// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.model

import kotlin.io.encoding.Base64

/** Physical hardware and current posture; neither gets its identity from an app window's size. */
data class DeviceAppearance(
    val type: Type,
    val rotation: Rotation? = null,
    val posture: Posture? = null,
) {
    enum class Type(val wire: String) {
        Phone("phone"), Tablet("tablet"), FoldableBook("foldable_book"), FoldableFlip("foldable_flip"),
        Foldable("foldable"), Laptop("laptop"), Desktop("desktop"), Tv("tv"), Watch("watch"),
        Car("car"), Speaker("speaker"), Headphones("headphones"), Unknown("unknown");

        val folding get() = this == Foldable || this == FoldableBook || this == FoldableFlip
        val rotates get() = this == Phone || this == Tablet || folding
    }

    /** Clockwise quarter turns relative to portrait. */
    enum class Rotation(val turns: Int) {
        R0(0), R90(1), R180(2), R270(3);

        val landscape get() = turns % 2 == 1
        val inverted get() = turns >= 2
        val wire get() = "r${turns * 90}"

        companion object {
            fun fromTurns(turns: Int) = entries[((turns % 4) + 4) % 4]
        }
    }

    enum class Posture(val wire: String) {
        Folded("folded"), Unfolded("unfolded"), HalfOpened("half_opened"), Standing("standing"),
    }

    init {
        require(rotation == null || type.rotates)
        require(posture == null || type.folding)
    }

    val glyph: Glyph get() {
        val landscape = rotation?.landscape == true
        val name = when (type) {
            Type.Phone -> if (landscape) "iphone.landscape" else "iphone"
            Type.Tablet -> if (landscape) "ipad.landscape" else "ipad"
            Type.Foldable, Type.FoldableBook, Type.FoldableFlip -> when (posture) {
                Posture.Unfolded -> if (landscape) "iphone.duo.open.landscape" else "iphone.duo.open.portrait"
                Posture.HalfOpened -> if (landscape) "iphone.duo.open.partial.landscape" else "iphone.duo.open.partial.portrait"
                Posture.Standing -> if (landscape) "iphone.duo.standing.landscape" else "iphone.duo.standing.portrait"
                else -> "iphone.duo"
            }
            Type.Laptop -> "laptopcomputer"
            Type.Desktop -> "desktopcomputer"
            Type.Tv -> "tv"
            Type.Watch -> "applewatch"
            Type.Car -> "car.side"
            Type.Speaker -> "homepod"
            Type.Headphones -> "headphones"
            Type.Unknown -> "airplay.audio"
        }
        val foldedSideways = type.folding && landscape && (posture == null || posture == Posture.Folded)
        return Glyph(name, (if (foldedSideways) 90 else 0) + if (rotation?.inverted == true) 180 else 0)
    }

    data class Glyph(val name: String, val rotateDegrees: Int)
}

object DeviceAppearanceV1 {
    private const val dataPrefix = "data:image/svg+xml;base64,"
    private const val v1Prefix = "v1:"
    const val maxSvgBytes = 12_000
    private const val maxUrlChars = 16_128

    fun iconUrl(appearance: DeviceAppearance, svg: String): String? {
        val bytes = svg.encodeToByteArray()
        if (bytes.size !in 1..maxSvgBytes) return null
        return "$dataPrefix${Base64.encode(bytes)}#$v1Prefix${fragment(appearance)}"
    }

    /** This accepts only the v1 state fragment. The payload is never decoded, rendered, or fetched. */
    fun fromIconUrl(value: String?): DeviceAppearance? {
        if (value == null || value.length > maxUrlChars || !value.startsWith(dataPrefix)) return null
        val hash = value.indexOf('#', dataPrefix.length)
        if (hash <= dataPrefix.length || !value.startsWith(v1Prefix, hash + 1)) return null
        val state = value.substring(hash + 1 + v1Prefix.length)
        if (state.length !in 1..64) return null
        val type = DeviceAppearance.Type.entries.firstOrNull { state.startsWith(it.wire + "-") } ?: return null
        val valueState = state.substring(type.wire.length + 1)
        val rotation = DeviceAppearance.Rotation.entries.firstOrNull { valueState.endsWith("_" + it.wire) || valueState == it.wire }
        val base = when {
            rotation == null -> valueState
            valueState == rotation.wire -> "default"
            else -> valueState.dropLast(rotation.wire.length + 1)
        }
        val posture = if (base == "default") null else DeviceAppearance.Posture.entries.firstOrNull { it.wire == base } ?: return null
        if ((!type.rotates && rotation != null) || (!type.folding && posture != null)) return null
        val result = DeviceAppearance(type, rotation, posture)
        // Reject aliases, duplicate components and noncanonical encodings, including trailing markup.
        return result.takeIf { fragment(it) == state }
    }

    private fun fragment(appearance: DeviceAppearance): String = buildString {
        append(appearance.type.wire).append('-')
        val posture = appearance.posture
        val rotation = appearance.rotation
        if (posture != null) append(posture.wire)
        if (posture != null && rotation != null) append('_')
        if (rotation != null) append(rotation.wire)
        if (posture == null && rotation == null) append("default")
    }
}
