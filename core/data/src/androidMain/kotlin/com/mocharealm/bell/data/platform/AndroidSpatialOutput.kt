// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.platform

import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothManager
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.Spatializer
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.mocharealm.foundation.audio.AndroidHeadTracker
import com.mocharealm.foundation.audio.AudioEngine

/** Control-thread only. Caller serializes edits with playback/route changes. */
internal class AndroidSpatialOutput(context: Context, private val routeChanged: () -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val bluetooth = context.getSystemService(BluetoothManager::class.java)
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = routeChanged()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = routeChanged()
    }
    private val trackingChanged = Spatializer.OnHeadTrackerAvailableListener { _, _ -> routeChanged() }
    private val dynamicSensor = object : SensorManager.DynamicSensorCallback() {
        override fun onDynamicSensorConnected(sensor: Sensor) = routeChanged()
        override fun onDynamicSensorDisconnected(sensor: Sensor) = routeChanged()
    }
    private var tracker: AndroidHeadTracker? = null
    private var sensorId: Int? = null
    private var selectedDevice: Int? = null
    private var prewarmed = false
    private var enabled = false
    private var headTracking = false
    private var listening = false
    private var playing = false

    fun setPreference(enabled: Boolean, headTracking: Boolean) {
        this.enabled = enabled
        this.headTracking = headTracking
        if (!enabled) {
            deactivate()
            observeRoute(false)
        } else if (playing) {
            observeRoute(true)
            refresh()
        }
    }

    /** Prepare the filter only while stopped; the stream is already dry. */
    fun prepareTrack() {
        stop()
        if (Build.VERSION.SDK_INT < 33) return
        // Prewarm even when disabled. Activating the validated route during
        // playback then changes only the render gate, never the AAudio stream.
        prewarmed = AudioEngine.prewarmAndroidHeadphoneHrir()
    }

    /** Playback, not Activity visibility, owns the headset sensor lease. */
    fun setPlaying(active: Boolean) {
        if (playing == active) return
        playing = active
        observeRoute(active && enabled)
        if (!active && tracker != null) {
            closeTracker()
            // Keep the validated headphone route, but drop stale samples and
            // use fixed pose until the same endpoint is proven after resume.
            selectedDevice?.let { AudioEngine.configureAndroidHeadphoneRoute(it, false) }
        }
    }

    fun refresh() {
        if (!playing) return
        if (!enabled || !prewarmed) {
            deactivate()
            return
        }
        val media = mediaDevice()?.takeIf(::isHeadphones)
        val actual = AudioEngine.unspatializedAndroidRouteId()
        val output = AudioEngine.outputInfo()?.callback
        if (media == null || actual != media.id || output?.channelCount != 2 ||
            output.channelMap != listOf(AudioEngine.OutputChannel.FrontLeft, AudioEngine.OutputChannel.FrontRight) ||
            AudioEngine.unspatializedAndroidRouteId() != actual
        ) {
            deactivate()
            return
        }
        val selected = actual
        if (selectedDevice != selected) deactivate()
        if (selectedDevice == null ||
            AudioEngine.headPoseCapabilities() and AudioEngine.HEAD_POSE_CAP_SOFTWARE_HEADPHONES == 0
        ) {
            closeTracker()
            if (!AudioEngine.configureAndroidHeadphoneRoute(selected, false)) return
            selectedDevice = selected
        }
        val manager = sensors
        val candidate = if (headTracking && manager != null) pairedTracker(manager, selected) else null
        if (candidate != null && tracker != null && sensorId == candidate.id) return
        if (candidate == null && tracker == null) return
        closeTracker()
        if (candidate != null && manager != null &&
            AudioEngine.configureAndroidHeadphoneRoute(selected, true)
        ) {
            tracker = AndroidHeadTracker.start(manager, candidate, handler)
            sensorId = candidate.id.takeIf { tracker != null }
        }
        if (tracker == null) AudioEngine.configureAndroidHeadphoneRoute(selected, false)
    }

    fun stop() {
        playing = false
        observeRoute(false)
        deactivate()
        prewarmed = false
    }

    private fun observeRoute(observe: Boolean) {
        if (Build.VERSION.SDK_INT < 33 || listening == observe) return
        listening = observe
        if (observe) {
            runCatching { audio?.registerAudioDeviceCallback(callback, handler) }
            runCatching { audio?.spatializer?.addOnHeadTrackerAvailableListener({ handler.post(it) }, trackingChanged) }
            runCatching { sensors?.registerDynamicSensorCallback(dynamicSensor, handler) }
        } else {
            runCatching { audio?.unregisterAudioDeviceCallback(callback) }
            runCatching { audio?.spatializer?.removeOnHeadTrackerAvailableListener(trackingChanged) }
            runCatching { sensors?.unregisterDynamicSensorCallback(dynamicSensor) }
        }
    }

    private fun deactivate() {
        closeTracker()
        if (selectedDevice != null)
            AudioEngine.configureHeadPose(AudioEngine.HeadPoseRoute.Unclassified, false)
        selectedDevice = null
    }

    private fun closeTracker() {
        tracker?.close()
        tracker = null
        sensorId = null
    }

    private fun mediaDevice(): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT < 33) return null
        return runCatching { audio?.getAudioDevicesForAttributes(media)?.singleOrNull() }.getOrNull()
    }

    private fun pairedTracker(manager: SensorManager, outputId: Int): Sensor? {
        if (Build.VERSION.SDK_INT < 33) return null
        val audioManager = audio ?: return null
        // Public APIs do not expose a Sensor → AudioDeviceInfo ID mapping. Associate
        // only when the sole connected headset is the active, verified AAudio media
        // endpoint, its system tracker is available, and only one raw dynamic
        // tracker is visible. Ambiguity remains fixed pose, never the phone IMU.
        return runCatching {
            val headset = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .filter(::isHeadphones).singleOrNull() ?: return null
            if (headset.id != outputId || !audioManager.spatializer.isHeadTrackerAvailable) return null
            manager.getDynamicSensorList(Sensor.TYPE_HEAD_TRACKER).singleOrNull()
        }.getOrNull()
    }

    private fun isHeadphones(device: AudioDeviceInfo): Boolean =
        when (device.type) {
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLE_HEADSET -> true
            // A2DP is also used by Bluetooth speakers. Only accept a known
            // headphone/headset device class; unavailable permission is unknown.
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> runCatching {
                val address = device.address.takeIf { it.isNotBlank() } ?: return@runCatching false
                val kind = bluetooth?.adapter?.getRemoteDevice(address)?.bluetoothClass?.deviceClass
                kind == BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES ||
                    kind == BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET
            }.getOrDefault(false)
            else -> false
        }
}
