// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowLayoutInfo
import com.mocharealm.bell.domain.model.DeviceAppearance
import com.mocharealm.bell.domain.model.DeviceAppearance.Posture
import com.mocharealm.bell.domain.model.DeviceAppearance.Rotation
import com.mocharealm.bell.domain.model.DeviceAppearance.Type
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.hypot

internal class AndroidDeviceAppearance(context: Context) {
    private val app = context.applicationContext
    private val defaultDisplay = app.getSystemService(DisplayManager::class.java)
    private val sensors = app.getSystemService(SensorManager::class.java)
    private val onMain = Handler(Looper.getMainLooper())
    private val hinge = sensors?.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE)?.takeIf {
        it.reportingMode == Sensor.REPORTING_MODE_ON_CHANGE
    }
    private val hasFoldedHardware = MutableStateFlow(hinge != null || app.packageManager.feature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE))
    private val windowPosture = MutableStateFlow<Posture?>(null)

    // Empty window layout never proves a closed or a non-foldable phone. A fold we've seen stays known.
    fun onLayout(displayId: Int?, info: WindowLayoutInfo?) {
        val fold = info?.displayFeatures?.filterIsInstance<FoldingFeature>()?.singleOrNull()
            ?.takeIf { displayId == Display.DEFAULT_DISPLAY }
        if (fold != null) hasFoldedHardware.value = true
        windowPosture.value = when (fold?.state) {
            FoldingFeature.State.FLAT -> Posture.Unfolded
            FoldingFeature.State.HALF_OPENED -> Posture.HalfOpened
            else -> null
        }
    }

    private val fixedChassis = when {
        app.packageManager.feature(PackageManager.FEATURE_WATCH) -> Type.Watch
        app.packageManager.feature(PackageManager.FEATURE_AUTOMOTIVE) -> Type.Car
        app.packageManager.feature(PackageManager.FEATURE_LEANBACK) || app.packageManager.feature(PackageManager.FEATURE_TELEVISION) -> Type.Tv
        else -> null
    }
    private val initialHandheld = snapshotDisplay().type

    val values = combine(displayStates(), hingeStates(), hasFoldedHardware, windowPosture) { display, hinge, isFoldable, fold ->
        val type = fixedChassis ?: if (isFoldable) Type.Foldable else initialHandheld.takeUnless { it == Type.Unknown } ?: display.type
        val posture = if (hinge == Posture.Folded) hinge else fold ?: hinge
        DeviceAppearance(type, display.rotation.takeIf { type.rotates }, posture.takeIf { type.folding })
    }.distinctUntilChanged()

    private data class DisplayReading(val type: Type, val rotation: Rotation? = null)

    @Suppress("DEPRECATION") // Real display metrics, deliberately not an Activity/window Configuration.
    private fun snapshotDisplay(): DisplayReading {
        val display = defaultDisplay?.getDisplay(Display.DEFAULT_DISPLAY) ?: return DisplayReading(Type.Unknown)
        val mode = display.mode
        if (mode.physicalWidth <= 0 || mode.physicalHeight <= 0) return DisplayReading(Type.Unknown)
        val naturalLandscape = mode.physicalWidth > mode.physicalHeight
        val rotation = Rotation.fromTurns(display.rotation + if (naturalLandscape) 1 else 0)
        val touchDisplay = app.packageManager.feature(PackageManager.FEATURE_TOUCHSCREEN)
        if (!touchDisplay) return DisplayReading(Type.Unknown, rotation)
        val metrics = DisplayMetrics().also(display::getRealMetrics)
        val densityX = metrics.xdpi.toDouble()
        val densityY = metrics.ydpi.toDouble()
        if (densityX !in 70.0..1_200.0 || densityY !in 70.0..1_200.0 || maxOf(densityX, densityY) / minOf(densityX, densityY) > 1.15) {
            return DisplayReading(Type.Unknown, rotation)
        }
        val inches = hypot(mode.physicalWidth / densityX, mode.physicalHeight / densityY)
        val type = when {
            inches in 7.1..17.0 -> Type.Tablet
            inches in 3.0..6.9 -> Type.Phone
            else -> Type.Unknown
        }
        return DisplayReading(type, rotation)
    }

    private fun displayStates() = callbackFlow {
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(id: Int) = onDisplayChanged(id)
            override fun onDisplayRemoved(id: Int) = onDisplayChanged(id)
            override fun onDisplayChanged(id: Int) {
                if (id == Display.DEFAULT_DISPLAY) trySend(snapshotDisplay())
            }
        }
        defaultDisplay?.registerDisplayListener(listener, onMain)
        trySend(snapshotDisplay())
        awaitClose { defaultDisplay?.unregisterDisplayListener(listener) }
    }.distinctUntilChanged()

    private fun hingeStates() = callbackFlow {
        trySend(null as Posture?)
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(event: SensorEvent) {
                val angle = event.values.firstOrNull()?.takeIf { it.isFinite() && it in 0f..180f } ?: return
                // Don't claim a particular hinge position near ambiguous thresholds.
                trySend(when {
                    angle <= 5f -> Posture.Folded
                    angle >= 175f -> Posture.Unfolded
                    angle in 15f..165f -> Posture.HalfOpened
                    else -> null
                })
            }
        }
        if (hinge != null) sensors?.registerListener(listener, hinge, SensorManager.SENSOR_DELAY_NORMAL, onMain)
        awaitClose { if (hinge != null) sensors?.unregisterListener(listener) }
    }.distinctUntilChanged()

    private fun PackageManager.feature(name: String) = hasSystemFeature(name)
}
