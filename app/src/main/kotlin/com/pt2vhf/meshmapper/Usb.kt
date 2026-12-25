package com.pt2vhf.meshmapper

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.SystemClock
import kotlinx.coroutines.delay
import org.meshtastic.sdk.InMemoryStorageProvider
import org.meshtastic.sdk.RadioClient
import org.meshtastic.sdk.transport.serial.AndroidUsbSerialPorts
import org.meshtastic.sdk.transport.serial.MESHTASTIC_USB_VENDOR_IDS

private const val USB = "usb:"
private const val RESTART_MS = 20_000L
private const val PERMISSION_ANSWER = "com.pt2vhf.meshmapper.USB_PERMISSION"

/** Whether the radio is reached by the cable instead of Bluetooth. */
val Radio.isUsb get() = isUsbAddress(address)

fun isUsbAddress(address: String) = address.startsWith(USB)

private val Context.usb get() = getSystemService(UsbManager::class.java)

/** Android names a device anew each time it is plugged in, so the radio is known by its maker's numbers. */
private val UsbDevice.address get() = USB + "%04x:%04x".format(vendorId, productId)

/** The devices on the cable that talk through a serial port, as every radio does. */
fun Context.usbRadios(): List<Radio> =
    usb.deviceList.values.filter { AndroidUsbSerialPorts.prober.probeDevice(it) != null }.map { Radio(it.address, it.productName) }

/**
 * Gives [onPlugged] each radio on the cable, those already there first. One that is back within [RESTART_MS] is not new,
 * because a radio leaves the cable for a moment when it restarts. Only what comes from the makers of radios counts, as
 * nobody chose it from a list. [seenAt] keeps when each was last there, from one call to the next.
 */
suspend fun Context.watchCable(seenAt: MutableMap<String, Long>, onPlugged: (Radio) -> Unit): Nothing {
    while (true) {
        val now = SystemClock.elapsedRealtime()
        val makers = usb.deviceList.values.filter { it.vendorId in MESHTASTIC_USB_VENDOR_IDS }.map { it.address }
        for (radio in usbRadios().filter { it.address in makers }) {
            if (seenAt.put(radio.address, now)?.let { now - it < RESTART_MS } != true) onPlugged(radio)
        }
        delay(1_000)
    }
}

/** The devices on the cable that no driver knows, by their maker's numbers, for telling what is wrong. */
fun Context.unknownUsbDevices(): List<String> =
    usb.deviceList.values.filter { AndroidUsbSerialPorts.prober.probeDevice(it) == null }
        .map { listOfNotNull(it.productName, it.address.removePrefix(USB)).joinToString(" ") }

/** The device at [address], once it is plugged in and the person has let the app use it. Asks each time it is plugged in. */
suspend fun Context.awaitUsb(address: String, onWait: () -> Unit): UsbDevice {
    var asked: String? = null
    var seen: String? = null
    while (true) {
        val device = usb.deviceList.values.firstOrNull { it.address == address }
        if (device != null && usb.hasPermission(device)) return device
        onWait()
        // Android may be asking already, by offering to open this app for the device just plugged in.
        val waited = device != null && device.deviceName == seen
        seen = device?.deviceName
        if (device != null && waited && device.deviceName != asked) {
            asked = device.deviceName
            // Nothing listens to the answer, as the loop sees it.
            val answer = Intent(PERMISSION_ANSWER).setPackage(packageName)
            usb.requestPermission(device, PendingIntent.getBroadcast(this, 0, answer, PendingIntent.FLAG_IMMUTABLE))
        }
        delay(2_000)
    }
}

/** For one connection only: a radio that comes back is another device to Android. */
fun Context.usbClient(device: UsbDevice): RadioClient = RadioClient.Builder()
    .transport(AndroidUsbSerialPorts.open(this, device))
    .storage(InMemoryStorageProvider())
    .autoReconnect(enabled = false)
    .autoSyncTimeOnConnect(true)
    .build()
