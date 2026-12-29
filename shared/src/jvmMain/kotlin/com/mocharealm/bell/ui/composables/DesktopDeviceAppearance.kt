// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import com.mocharealm.bell.domain.model.DeviceAppearance
import com.mocharealm.bell.domain.model.DeviceAppearance.Type
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.win32.StdCallLibrary
import io.github.neoruaa.glasmio.icons.loadSfComposePublicOutline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/** No screen/window measurement determines desktop machine type. Probe once, without retaining hardware IDs. */
fun desktopDeviceAppearances(): Flow<DeviceAppearance> = flow {
    emit(DeviceAppearance(withContext(Dispatchers.IO) { cachedDesktopChassis }))
}

fun desktopDeviceAppearanceIconUrls(appearances: Flow<DeviceAppearance>) =
    deviceAppearanceIconUrls(appearances, ::loadSfComposePublicOutline)

private val cachedDesktopChassis by lazy(::detectDesktopChassis)

private fun detectDesktopChassis(): Type = when {
    System.getProperty("os.name").startsWith("Windows", ignoreCase = true) -> runCatching { windowsChassis() }.getOrDefault(Type.Unknown)
    System.getProperty("os.name").startsWith("Mac", ignoreCase = true) -> runCatching { macChassis() }.getOrDefault(Type.Unknown)
    System.getProperty("os.name").startsWith("Linux", ignoreCase = true) -> runCatching {
        if (virtualMachine(listOf("sys_vendor", "product_name").map { File("/sys/class/dmi/id", it).readText().trim() })) Type.Unknown
        else dmiType(File("/sys/class/dmi/id/chassis_type").readText().trim().toInt())
    }.getOrDefault(Type.Unknown)
    else -> Type.Unknown
}

internal interface FirmwareTable : StdCallLibrary {
    fun GetSystemFirmwareTable(provider: Int, table: Int, buffer: Pointer?, size: Int): Int
}

private fun windowsChassis(): Type {
    val firmware = Native.load("kernel32", FirmwareTable::class.java)
    val rawSMBIOS = 0x52534D42 // 'RSMB' documented by GetSystemFirmwareTable.
    val length = firmware.GetSystemFirmwareTable(rawSMBIOS, 0, null, 0)
    if (length !in 8..1_048_576) return Type.Unknown
    return Memory(length.toLong()).use { memory ->
        val read = firmware.GetSystemFirmwareTable(rawSMBIOS, 0, memory, length)
        if (read != length) Type.Unknown else parseRawSmBiosChassis(memory.getByteArray(0, length))
    }
}

internal fun parseRawSmBiosChassis(raw: ByteArray): Type {
    if (raw.size < 8) return Type.Unknown
    fun byte(i: Int): Int = raw[i].toInt() and 0xff
    val announced = (0..3).fold(0L) { accumulator, i -> accumulator or (byte(i + 4).toLong() shl (i * 8)) }
    if (announced !in 0L..(raw.size - 8).toLong()) return Type.Unknown
    val end = (announced + 8).toInt()
    var at = 8
    var enclosure = Type.Unknown
    while (at + 4 <= end) {
        val kind = byte(at)
        val header = byte(at + 1)
        if (header < 4 || at + header > end) return Type.Unknown
        var stringsEnd = at + header
        while (stringsEnd + 1 < end && (raw[stringsEnd] != 0.toByte() || raw[stringsEnd + 1] != 0.toByte())) stringsEnd++
        if (stringsEnd + 1 >= end) return Type.Unknown
        if (kind == 1 && header >= 6) {
            val strings = raw.decodeToString(at + header, stringsEnd).split('\u0000')
            val labels = (4..5).mapNotNull { strings.getOrNull(byte(at + it) - 1) }
            if (virtualMachine(labels)) return Type.Unknown
        }
        if (kind == 3 && header >= 6) enclosure = dmiType(byte(at + 5) and 0x7f)
        if (kind == 127) break
        at = stringsEnd + 2
    }
    return enclosure
}

private fun virtualMachine(labels: List<String>) = labels.any { label ->
    val value = label.lowercase()
    listOf("virtual machine", "virtualbox", "vmware", "virtualmac", "qemu", "kvm", "bhyve", "hyper-v", "parallels", "xen").any { it in value }
}

private fun dmiType(value: Int): Type = when (value) {
    3, 4, 5, 6, 7, 13, 15, 16, 17, 23, 24, 35, 36 -> Type.Desktop
    8, 9, 10, 14, 31 -> Type.Laptop
    30, 32 -> Type.Tablet
    else -> Type.Unknown
}

private fun macChassis(): Type {
    val process = ProcessBuilder("/usr/sbin/sysctl", "-n", "hw.model").start()
    if (!process.waitFor(750, TimeUnit.MILLISECONDS)) {
        process.destroyForcibly()
        return Type.Unknown
    }
    val model = process.inputStream.bufferedReader().use { it.readLine().orEmpty() }
    if (process.exitValue() != 0 || virtualMachine(listOf(model))) return Type.Unknown
    return when {
        model.startsWith("MacBook") -> Type.Laptop
        model.startsWith("iMac") || model.startsWith("Macmini") || model.startsWith("MacPro") || model.startsWith("MacStudio") -> Type.Desktop
        // Apple Silicon generic Mac<major>,<minor> does not encode the physical shape.
        else -> Type.Unknown
    }
}
