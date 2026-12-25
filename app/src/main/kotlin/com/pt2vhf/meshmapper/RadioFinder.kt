package com.pt2vhf.meshmapper

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import com.pt2vhf.meshmapper.core.isRadioName
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.sdk.transport.ble.BleScanner
import kotlin.time.Duration.Companion.seconds

/** How long the preferred radio has to show up before another one is taken. */
private val PREFERRED_WAIT = 10.seconds

/** A radio for the person to choose. [link] says how this phone knows it when it is not simply advertising nearby. */
data class FoundRadio(val radio: Radio, val link: Link)

enum class Link { NEARBY, PAIRED, IN_USE }

/**
 * The radios that this phone is connected to, through any app, or has paired with. A connected radio stops advertising,
 * so a scan never shows the one that the official app is using.
 */
@SuppressLint("MissingPermission") // The list opens only once Bluetooth is granted.
fun Context.radiosOfThisPhone(): List<FoundRadio> {
    val manager = getSystemService(BluetoothManager::class.java)
    val connected = manager.getConnectedDevices(BluetoothProfile.GATT).map { it to Link.IN_USE }
    val paired = manager.adapter?.bondedDevices.orEmpty().map { it to Link.PAIRED }
    return (connected + paired).distinctBy { (device, _) -> device.address }
        .filter { (device, _) -> isRadioName(device.name) }
        .map { (device, link) -> FoundRadio(Radio(device.address, device.name), link) }
}

/**
 * The first of [radios] that is in range, waiting until one is. A radio that the official app holds counts as in
 * range, because it stops advertising while connected.
 */
suspend fun Context.findRadio(radios: List<Radio>): Radio {
    val preferred = radios.first()
    if (radios.size == 1) return preferred
    val seen = radios.map { it.address }.filterTo(mutableSetOf()) { isRadioInUse(it) }
    if (preferred.address !in seen) {
        withTimeoutOrNull(PREFERRED_WAIT) {
            BleScanner.scan().first {
                seen += it.address
                it.address == preferred.address
            }
        }
    }
    radios.firstOrNull { it.address in seen }?.let { return it }
    val found = BleScanner.scan().first { heard -> radios.any { it.address == heard.address } }
    return radios.first { it.address == found.address }
}
