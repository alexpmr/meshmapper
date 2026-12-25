package com.pt2vhf.meshmapper.core

import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Telemetry
import java.io.IOException

/** The radio's battery. [percent] is null when the radio only says that it has external power. */
data class Battery(val percent: Int?, val charging: Boolean)

// What the firmware's Power writes about once a minute while there is a battery.
private val batteryLine = Regex("""Battery: usbPower=\d, isCharging=(\d), batMv=-?\d+, batPct=(\d+)""")

/** What a line of the radio's debug log says about its battery, or null when it is about anything else. */
fun batteryIn(line: String): Battery? {
    val (charging, percent) = batteryLine.matchEntire(line.trim())?.destructured ?: return null
    return Battery(percent.toInt().coerceAtMost(100), charging == "1")
}

/** What [packet] says about the battery of [ownNode], the connected radio; null when it says nothing. */
fun batteryIn(packet: MeshPacket, ownNode: Int): Battery? {
    val data = packet.decoded?.takeIf { packet.from == ownNode && it.portnum == PortNum.TELEMETRY_APP } ?: return null
    val level = try {
        Telemetry.ADAPTER.decode(data.payload).device_metrics?.battery_level
    } catch (_: IOException) {
        null
    } ?: return null
    // The firmware writes 101 for a radio that is charging or has no battery.
    return if (level > 100) Battery(null, charging = true) else Battery(level, charging = false)
}
