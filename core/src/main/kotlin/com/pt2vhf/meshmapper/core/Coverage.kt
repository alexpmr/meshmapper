package com.pt2vhf.meshmapper.core

import org.meshtastic.proto.MeshPacket

/** Where the phone was. [timeMillis] is when the fix was taken. */
data class Fix(val lat: Double, val lon: Double, val accuracyM: Float, val timeMillis: Long)

/** One packet heard over LoRa, placed where the phone was at that moment. */
data class Sample(
    val timeMillis: Long,
    val lat: Double,
    val lon: Double,
    val accuracyM: Float,
    val rssi: Int,
    val snr: Float,
    /** SNR above the weakest signal the radio's LoRa settings can decode, in dB. */
    val marginDb: Float,
)

// The radio queues packets while no phone is connected; an old one was heard somewhere else.
private const val MAX_PACKET_AGE_S = 30L
// rx_time has whole seconds and the radio's clock may run slightly ahead of the phone's.
private const val MAX_CLOCK_LEAD_S = 5L
private const val MAX_FIX_AGE_MS = 15_000L
private const val MAX_FIX_ACCURACY_M = 50f

/** The radio hands over its queue right after connecting, so nothing counts until this much later. */
const val CONNECT_SETTLE_MS = 15_000L

/**
 * The reading [packet] gives, or null when it says nothing about coverage here: it came through MQTT or another
 * non-radio path, was sent by our own node, was queued earlier, or there is no good fix to place it.
 */
fun sampleOf(packet: MeshPacket, ownNode: Int, spreadFactor: Int, fix: Fix?, nowMillis: Long): Sample? {
    val rssi = packet.rx_rssi?.takeIf { it != 0 } ?: return null
    val heardAt = packet.rx_time?.takeIf { it != 0 } ?: return null
    val ageS = nowMillis / 1000 - (heardAt.toLong() and 0xFFFFFFFFL)
    if (packet.from == ownNode || packet.via_mqtt || !packet.cameOverLora()) return null
    if (ageS !in -MAX_CLOCK_LEAD_S..MAX_PACKET_AGE_S) return null
    if (fix == null || nowMillis - fix.timeMillis > MAX_FIX_AGE_MS || fix.accuracyM > MAX_FIX_ACCURACY_M) return null
    return Sample(
        timeMillis = nowMillis,
        lat = fix.lat,
        lon = fix.lon,
        accuracyM = fix.accuracyM,
        rssi = rssi,
        snr = packet.rx_snr,
        marginDb = packet.rx_snr - snrLimit(spreadFactor),
    )
}

private fun MeshPacket.cameOverLora() = when (transport_mechanism) {
    MeshPacket.TransportMechanism.TRANSPORT_LORA,
    MeshPacket.TransportMechanism.TRANSPORT_LORA_ALT1,
    MeshPacket.TransportMechanism.TRANSPORT_LORA_ALT2,
    MeshPacket.TransportMechanism.TRANSPORT_LORA_ALT3,
    // Firmware older than this field leaves it at the default.
    MeshPacket.TransportMechanism.TRANSPORT_INTERNAL -> true
    else -> false
}
