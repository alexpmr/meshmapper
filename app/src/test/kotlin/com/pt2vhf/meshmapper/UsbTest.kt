package com.pt2vhf.meshmapper

import android.hardware.usb.UsbConfiguration
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Parcelable
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [35])
class UsbTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()

    /** Android has no public way to make a device, so this uses its own hidden one. [interfaces] are classes and subclasses. */
    private fun plug(path: String, vendor: Int, product: Int, name: String, vararg interfaces: Pair<Int, Int>) {
        val configuration = UsbConfiguration::class.java.constructors.first { it.parameterCount == 4 }.newInstance(1, null, 0, 250) as UsbConfiguration
        val parts = interfaces.mapIndexed { index, (type, subtype) ->
            UsbInterface::class.java.constructors.first { it.parameterCount == 6 }.newInstance(index, 0, null, type, subtype, 0) as Parcelable
        }
        for (part in parts) UsbInterface::class.java.getMethod("setEndpoints", Array<Parcelable>::class.java).invoke(part, emptyArray<Parcelable>())
        UsbConfiguration::class.java.getMethod("setInterfaces", Array<Parcelable>::class.java).invoke(configuration, parts.toTypedArray())
        val builder = Class.forName("android.hardware.usb.UsbDevice\$Builder").constructors.first { it.parameterCount > 0 }.newInstance(
            path, vendor, product, 0xEF, 2, 1, "Maker", name, "1.0", arrayOf(configuration), "123", false, false, false, false, false,
        )
        val reader = java.lang.reflect.Proxy.newProxyInstance(
            javaClass.classLoader,
            arrayOf(Class.forName("android.hardware.usb.IUsbSerialReader")),
        ) { _, _, _ -> null }
        val device = builder.javaClass.methods.first { it.name == "build" }.invoke(builder, reader) as UsbDevice
        shadowOf(app.getSystemService(UsbManager::class.java)).addOrUpdateUsbDevice(device, false)
    }

    @Test
    fun `radios on the cable are found by their chip, and other devices are only told about`() {
        // A Heltec V4, whose processor has USB of its own, with a debugging port besides the serial one.
        plug("/dev/bus/usb/001/002", 0x303A, 0x1001, "USB JTAG/serial debug unit", 2 to 2, 10 to 0, 255 to 255)
        plug("/dev/bus/usb/001/003", 0x10C4, 0xEA60, "CP2102 USB to UART Bridge Controller", 255 to 0)
        plug("/dev/bus/usb/001/004", 0x046D, 0xC52B, "Mouse", 3 to 1)
        assertEquals(setOf("usb:303a:1001", "usb:10c4:ea60"), app.usbRadios().map { it.address }.toSet())
        assertEquals(listOf("Mouse 046d:c52b"), app.unknownUsbDevices())
    }
}
