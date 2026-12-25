package com.pt2vhf.meshmapper.core

import org.meshtastic.proto.Config.LoRaConfig.ModemPreset
import org.meshtastic.proto.MeshPacket

// What the firmware's printPacket() writes for each packet the LoRa chip receives. It leaves out the SNR,
// the hop start and the relay when they are 0.
private val received = Regex("""Lora RX \(id=0x([0-9a-f]+) fr=0x([0-9a-f]{8}) .*""")
private val hopLimit = Regex(""" HopLim=(\d+)""")
private val hopStart = Regex(""" hopStart=(\d+)""")
private val relay = Regex(""" relay=0x([0-9a-f]+)""")
private val rssi = Regex(""" rxRSSI=(-?\d+)""")
private val snr = Regex(""" rxSNR=([^ )]*)""")

/**
 * The reception that a line of the radio's debug log reports, or null when the line is about anything else.
 * The radio sends log lines as they happen and keeps none for later, so the packet was heard at [nowMillis].
 */
fun receptionIn(line: String, nowMillis: Long): MeshPacket? {
    val (id, from) = received.matchEntire(line.trim())?.destructured ?: return null
    val rxRssi = rssi.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return null
    val snrText = snr.find(line)?.groupValues?.get(1)
    val rxSnr = if (snrText == null) 0f else snrText.toFloatOrNull() ?: return null
    return MeshPacket.Builder().apply {
        this.id = id.toUIntOrNull(16)?.toInt() ?: 0
        this.from = from.toUInt(16).toInt()
        rx_rssi = rxRssi
        rx_snr = rxSnr
        rx_time = (nowMillis / 1000).toInt()
        hop_limit = hopLimit.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        hop_start = hopStart.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        relay_node = relay.find(line)?.groupValues?.get(1)?.toIntOrNull(16) ?: 0
        via_mqtt = " via MQTT" in line
        transport_mechanism = MeshPacket.TransportMechanism.TRANSPORT_LORA
    }.build()
}

private val radioSet = Regex("""Set radio: region=.*, config=(\d+), ch=.*""")

/** The LoRa settings that a log line reports the radio has just switched to; null when it is about anything else. */
fun presetSetIn(line: String): LoraSettings? =
    radioSet.matchEntire(line.trim())?.groupValues?.get(1)?.toIntOrNull()?.let(ModemPreset::fromValue)?.settings()
