// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.mesh

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** Static vertex attributes. The two fields are interpolated at draw time. */
internal class FengGrid(val calm: FloatArray, val folded: FloatArray) {
    fun project(out: FloatArray, width: Float, height: Float, lyrics: Float, wave: Float) {
        val pad = maxOf(width, height) * .03f
        for (i in out.indices step 2) {
            val x = calm[i] + (folded[i] - calm[i]) * wave
            val y = calm[i + 1] + (folded[i + 1] - calm[i + 1]) * wave
            out[i] = (uv[i] + (x - uv[i]) * lyrics) * (width + pad * 2) - pad
            out[i + 1] = (uv[i + 1] + (y - uv[i + 1]) * lyrics) * (height + pad * 2) - pad
        }
    }

    companion object {
        const val SIDE = 65
        const val COUNT = SIDE * SIDE
        val uv =
            FloatArray(COUNT * 2) { i ->
                val vertex = i / 2
                (if (i % 2 == 0) vertex % SIDE else vertex / SIDE) / 64f
            }
        val indices =
            ShortArray(64 * 64 * 6).apply {
                var k = 0
                for (y in 0 until 64) for (x in 0 until 64) {
                    val a = y * SIDE + x
                    this[k++] = a.toShort()
                    this[k++] = (a + 1).toShort()
                    this[k++] = (a + SIDE).toShort()
                    this[k++] = (a + 1).toShort()
                    this[k++] = (a + SIDE + 1).toShort()
                    this[k++] = (a + SIDE).toShort()
                }
            }

        // Evaluate each cubic B-spline span once at its shared boundary.
        private val basis =
            Array(SIDE) { i ->
                val t = i % 8 / 8f
                val u = 1f - t
                floatArrayOf(
                    u * u * u,
                    4f - 6f * t * t + 3f * t * t * t,
                    4f - 6f * u * u + 3f * u * u * u,
                    t * t * t,
                )
            }

        private fun sample(control: FloatArray): FloatArray {
            val output = FloatArray(COUNT * 2)
            for (y in 0 until SIDE) for (x in 0 until SIDE) {
                val index = (y * SIDE + x) * 2
                for (j in 0..3) for (i in 0..3) {
                    val col = (x / 8 + i - 1).coerceIn(0, 8)
                    val row = (y / 8 + j - 1).coerceIn(0, 8)
                    val source = (row * 9 + col) * 2
                    val weight = basis[x][i] * basis[y][j] / 36f
                    output[index] += weight * control[source]
                    output[index + 1] += weight * control[source + 1]
                }
            }
            return output
        }

        fun generate(random: Random = Random.Default): FengGrid {
            val field = WarpField(random)
            val calm = FloatArray(162)
            val folded = FloatArray(162)
            for (i in 0 until 81) {
                val x = (i % 9) / 8.0
                val y = (i / 9) / 8.0
                field.evaluate(x, 1.0 - y, calm, folded, i * 2)
            }
            return FengGrid(sample(calm), sample(folded))
        }
    }
}

private class WarpField(random: Random) {
    private val tilt = random.nextDouble(-PI, PI)
    private val c = cos(tilt)
    private val s = sin(tilt)
    private val stretchX = random.nextDouble(.06, .17)
    private val stretchY = random.nextDouble(.08, .20)
    private val shear = random.nextDouble(-.09, .09)
    private val twist = random.nextDouble(-.09, .09)
    private val amplitude = random.nextDouble(.035, .075)
    private val waves = DoubleArray(8) { random.nextDouble(-1.0, 1.0) }
    private val calmMotion = random.nextDouble(.025, .055)
    private val calmFold = random.nextDouble(.08, .16)
    private val vortices = List(random.nextInt(2, 5)) { Vortex(random) }
    private val folds: List<Fold>

    init {
        val theta = random.nextDouble(PI / 18, PI / 6)
        val angle = if (random.nextBoolean()) theta else PI - theta
        val x = random.nextDouble(.38, .62)
        val y = random.nextDouble(.38, .62)
        val spread = random.nextDouble(.13, .20)
        val dx = -sin(angle) * spread
        val dy = cos(angle) * spread
        val first = Fold(random, x + dx, y + dy, angle)
        folds =
            listOf(
                first,
                Fold(random, x - dx, y - dy, angle, first),
                Fold(
                    random,
                    random.nextDouble(.34, .66),
                    random.nextDouble(.34, .66),
                    angle + random.nextDouble(PI / 3, 2 * PI / 3),
                ),
            )
    }

    fun evaluate(x: Double, y: Double, calm: FloatArray, full: FloatArray, index: Int) {
        val u = x - .5
        val v = y - .5
        val a = (u * c + v * s) * stretchX
        val b = (v * c - u * s) * stretchY
        val sx = sin(x * PI)
        val sy = sin(y * PI)
        fun wave(i: Int) =
            amplitude *
                (.35 + .65 * sx * sy) *
                (waves[i] * sx * cos(y * PI) +
                    waves[i + 1] * sy * cos(x * PI) +
                    .55 *
                        (waves[i + 2] * sy * sin(2 * x * PI) + waves[i + 3] * sx * sin(2 * y * PI)))
        var dx = a * c - b * s + (shear - twist) * v + wave(0)
        var dy = a * s + b * c + (twist + .35 * shear) * u + wave(4)
        for (eddy in vortices) {
            val ex = (x - eddy.x) / eddy.radius
            val ey = (y - eddy.y) / eddy.radius
            val strength = exp(-.5 * (ex * ex + ey * ey))
            dx += (eddy.push * ex - eddy.spin * ey) * strength
            dy += (eddy.push * ey + eddy.spin * ex) * strength
        }
        var fx = 0.0
        var fy = 0.0
        for (fold in folds) with(fold) {
            val px = x - centerX
            val py = y - centerY
            val along = (px * tx + py * ty) / length
            val p = PI * along + phase
            val q = 2 * PI * along + phase2
            val distance = py * tx - px * ty - bend * sin(p) - bend2 * sin(q)
            val slope = PI * (bend * cos(p) + 2 * bend2 * cos(q)) / length
            val t2 = along * along
            val t4 = t2 * t2
            val weight = exp(-.5 * (t4 * t4 + distance * distance * falloff))
            val normal = -distance * depth / hypot(1.0, slope)
            fx += weight * (tx * slide + (-ty - slope * tx) * normal)
            fy += weight * (ty * slide + (tx - slope * ty) * normal)
        }
        fun edge(coord: Double, delta: Double) =
            when (coord) {
                0.0 -> minOf(-.025, delta)
                1.0 -> maxOf(1.025, 1 + delta)
                else -> coord + delta
            }.toFloat()
        calm[index] = edge(x, dx * calmMotion + fx * calmFold)
        calm[index + 1] = 1f - edge(y, dy * calmMotion + fy * calmFold)
        full[index] = edge(x, dx + fx)
        full[index + 1] = 1f - edge(y, dy + fy)
    }

    private class Vortex(r: Random) {
        val x = r.nextDouble(.14, .86)
        val y = r.nextDouble(.14, .86)
        val radius = r.nextDouble(.20, .40)
        val push = r.nextDouble(.05, .15)
        val spin = r.nextDouble(-.12, .12)
    }

    private class Fold(
        r: Random,
        val centerX: Double,
        val centerY: Double,
        angle: Double,
        pair: Fold? = null,
    ) {
        val tx = cos(angle)
        val ty = sin(angle)
        val length = r.nextDouble(.70, .94)
        val depth = r.nextDouble(1.24, 1.56)
        val slide = r.nextDouble(-.035, .035)
        val phase: Double = pair?.phase ?: r.nextDouble(-PI, PI)
        val phase2: Double = pair?.phase2 ?: r.nextDouble(-PI, PI)
        val bend: Double = pair?.bend ?: r.nextDouble(.045, .09)
        val bend2: Double = pair?.bend2 ?: r.nextDouble(.018, .048)
        private val width = r.nextDouble(.078, .115)
        val falloff = r.nextDouble(.9, 1.18) / (width * width)
    }
}
