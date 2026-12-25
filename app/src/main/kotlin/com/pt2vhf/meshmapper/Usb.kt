package com.pt2vhf.meshmapper

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import kotlinx.coroutines.delay
import org.meshtastic.sdk.InMemoryStorageProvider
import org.meshtastic.sdk.RadioClient
import org.meshtastic.sdk.transport.serial.AndroidUsbSerialPorts

private const val USB = "usb:"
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

/** The device at [address], once it is plugged in and the person has let the app use it. Asks each time it is plugged in. */
suspend fun Context.awaitUsb(address: String, onWait: () -> Unit): UsbDevice {
    var asked: String? = null
    while (true) {
        val device = usb.deviceList.values.firstOrNull { it.address == address }
        if (device != null && usb.hasPermission(device)) return device
        onWait()
        if (device != null && device.deviceName != asked) {
            asked = device.deviceName
            // Nothing listens to the answer, as the loop sees it.
            val answer = Intent(PERMISSION_ANSWER).setPackage(packageName)
            usb.requestPermission(device, PendingIntent.getBroadcast(this, 0, answer, PendingIntent.FLAG_IMMUTABLE))
        }
        delay(1_000)
    }
}

/** For one connection only: a radio that comes back is another device to Android. */
fun Context.usbClient(device: UsbDevice): RadioClient = RadioClient.Builder()
    .transport(AndroidUsbSerialPorts.open(this, device))
    .storage(InMemoryStorageProvider())
    .autoReconnect(enabled = false)
    .autoSyncTimeOnConnect(true)
    .build()
