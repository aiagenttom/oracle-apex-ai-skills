@file:SuppressLint("InlinedApi")

package io.github.aiagenttom.miclive.audio

import android.annotation.SuppressLint
import android.media.AudioDeviceInfo
import android.media.AudioManager

data class OutputDevice(
    val id: Int,
    val name: String,
    val type: Int,
    val isBluetooth: Boolean,
    /** True for SCO/HFP capable devices, i.e. Bluetooth headsets. */
    val supportsHeadsetMode: Boolean
)

// The TYPE_BLE_* constants were added in API 31. They are compile time constants, so they
// inline into this file and simply never match on older devices - hence the file wide
// InlinedApi suppression instead of version guards.
private val BLUETOOTH_TYPES = setOf(
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_BLE_SPEAKER,
    AudioDeviceInfo.TYPE_BLE_BROADCAST
)

private val HEADSET_TYPES = setOf(
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    AudioDeviceInfo.TYPE_BLE_HEADSET
)

/** Output devices that are sensible targets for a live PA signal. */
fun AudioManager.selectableOutputs(): List<OutputDevice> =
    getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        .filter { it.type in RELEVANT_TYPES }
        .map { device ->
            OutputDevice(
                id = device.id,
                name = device.describe(),
                type = device.type,
                isBluetooth = device.type in BLUETOOTH_TYPES,
                supportsHeadsetMode = device.type in HEADSET_TYPES
            )
        }
        // Bluetooth first, that is what this app is for.
        .sortedByDescending { it.isBluetooth }

fun AudioManager.bluetoothOutputs(): List<OutputDevice> = selectableOutputs().filter { it.isBluetooth }

fun AudioManager.findOutput(id: Int): AudioDeviceInfo? =
    getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.id == id }

fun AudioManager.findScoOutput(): AudioDeviceInfo? =
    getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type in HEADSET_TYPES }

private val RELEVANT_TYPES = BLUETOOTH_TYPES + setOf(
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_USB_DEVICE
)

private fun AudioDeviceInfo.describe(): String {
    val product = productName?.toString()?.trim().orEmpty()
    val fallback = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth-Lautsprecher"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth-Headset"
        AudioDeviceInfo.TYPE_BLE_HEADSET -> "LE-Audio-Headset"
        AudioDeviceInfo.TYPE_BLE_SPEAKER -> "LE-Audio-Lautsprecher"
        AudioDeviceInfo.TYPE_BLE_BROADCAST -> "LE-Audio-Broadcast"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Telefonlautsprecher"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Kabelkopfhörer"
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB-Audiogerät"
        else -> "Audioausgang"
    }
    if (product.isEmpty()) return fallback
    val suffix = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET -> " (Headset)"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> " (A2DP)"
        else -> ""
    }
    return product + suffix
}
