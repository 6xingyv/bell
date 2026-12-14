// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.mesh

/** Match the delayed window metrics to a draw of this background, at most once per frame. */
internal class MeshResolution {
    private val recorded = LongArray(8)
    private var cursor = 0
    private var pressure = 0
    private var level = 0

    // Multiply the *capped* resolution so a step also matters on large displays.
    val factor: Float
        get() = 1f - level * .1f

    fun record(timeNanos: Long) {
        recorded[cursor] = timeNanos
        cursor = (cursor + 1) % recorded.size
    }

    fun resetSamples() {
        recorded.fill(0)
        pressure = 0
    }

    fun sample(vsync: Long, duration: Long, gpu: Long, budget: Long) {
        if (vsync <= 0 || duration <= 0) return
        var match = -1
        for (i in recorded.indices) {
            val time = recorded[i]
            if (time < vsync) recorded[i] = 0
            else if (time - vsync <= duration && (match < 0 || time < recorded[match])) match = i
        }
        if (match < 0) return
        recorded[match] = 0
        if (gpu <= 0 || budget <= 0) return
        // Lower quality after sustained pressure. Recovery is deliberately much slower.
        val load = gpu.toDouble() / budget
        pressure =
            when {
                load > .78 -> pressure.coerceAtLeast(0) + 1
                load < .42 -> pressure.coerceAtMost(0) - 1
                else -> 0
            }
        if (pressure >= 6 || pressure <= -60) {
            level = (level + if (pressure > 0) 1 else -1).coerceIn(0, 4)
            pressure = 0
        }
    }
}
