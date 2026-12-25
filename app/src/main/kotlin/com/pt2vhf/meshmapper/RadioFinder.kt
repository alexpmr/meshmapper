package com.pt2vhf.meshmapper

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.bluetooth.le.ScanSettings
import android.util.Log
import com.juul.kable.ObsoleteKableApi
import com.juul.kable.Scanner
import com.pt2vhf.meshmapper.core.isRadioName
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.sdk.transport.ble.BleConstants
import org.meshtastic.sdk.transport.ble.BleScanner
import kotlin.time.Duration.Companion.seconds

/** How long the preferred radio has to show up before another one is taken. */
private val PREFERRED_WAIT = 10.seconds

/** A radio for the person to choose. [link] says how this phone knows it when it is not simply advertising nearby. */
data class FoundRadio(val radio: Radio, val link: Link)

/** What a device that advertises nearby is: a radio, or null for anything else, which only shows that the scan works. */
class Heard(val address: String, val radio: Radio?)

/**
 * Everything that advertises nearby, for a list that the person is looking at: it searches all the time instead of now
 * and then, and also takes a radio that does not say what it is but has the name of one.
 */
@OptIn(ObsoleteKableApi::class)
fun scanAround(): Flow<Heard> = flow {
    val scanner = Scanner { scanSettings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build() }
    emitAll(
        scanner.advertisements.map { ad ->
            val address = ad.identifier
            val name = ad.name?.ifBlank { null } ?: ad.peripheralName?.ifBlank { null }
            Heard(address, if (BleConstants.MESH_SERVICE_UUID in ad.uuids || isRadioName(name)) Radio(address, name) else null)
        },
    )
}

/** In the order they are listed: what can be used right now comes before what this phone only remembers. */
enum class Link { CABLE, NEARBY, IN_USE, PAIRED }

/** The new radio is what the person looks for, so the many that a phone may have paired with do not push it down. */
fun Collection<FoundRadio>.inOrder() = sortedWith(compareBy({ it.link }, { it.radio.name ?: "~" }, { it.radio.address }))

/**
 * The radios on the USB cable, and those that this phone is connected to, through any app, or has paired with. A connected radio stops advertising,
 * so a scan never shows the one that the official app is using.
 */
@SuppressLint("MissingPermission") // The list opens only once Bluetooth is granted.
fun Context.radiosOfThisPhone(): List<FoundRadio> {
    val cabled = usbRadios().map { FoundRadio(it, Link.CABLE) }
    val manager = getSystemService(BluetoothManager::class.java)
    val connected = manager.getConnectedDevices(BluetoothProfile.GATT).map { it to Link.IN_USE }
    val paired = manager.adapter?.bondedDevices.orEmpty().map { it to Link.PAIRED }
    return cabled + (connected + paired).distinctBy { (device, _) -> device.address }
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
    usbRadios().mapTo(seen) { it.address }
    val sightings = sightings(withCable = radios.any { it.isUsb })
    if (preferred.address !in seen) {
        withTimeoutOrNull(PREFERRED_WAIT) {
            sightings.first {
                seen += it
                it == preferred.address
            }
        }
    }
    radios.firstOrNull { it.address in seen }?.let { return it }
    val found = sightings.first { heard -> radios.any { it.address == heard } }
    return radios.first { it.address == found }
}

/** The address of each radio as it shows up. Without Bluetooth, the cable still works. */
private fun Context.sightings(withCable: Boolean): Flow<String> {
    val nearby = BleScanner.scan().map { it.address }
    if (!withCable) return nearby
    val cabled = flow {
        while (true) {
            usbRadios().forEach { emit(it.address) }
            delay(1_000)
        }
    }
    return merge(cabled, nearby.catch { Log.i("Radios", "Only the cable is left", it) })
}
