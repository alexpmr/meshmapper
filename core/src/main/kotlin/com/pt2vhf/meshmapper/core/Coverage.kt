package com.pt2vhf.meshmapper.core

import org.meshtastic.proto.MeshPacket

/** Where the phone was. [timeMillis] is when the fix was taken. */
data class Fix(val lat: Double, val lon: Double, val accuracyM: Float, val timeMillis: Long) {
    val isPrecise get() = accuracyM <= MAX_FIX_ACCURACY_M
}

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

/** What became of a packet: a place on the map, or the reason it has none. */
sealed interface Reading {
    data class Placed(val sample: Sample) : Reading

    /** Says nothing about coverage here: our own packet, or one with no radio signal of its own. */
    data object NotHeard : Reading

    /** Reached the radio, or its sender's mesh, over the internet. */
    data object FromInternet : Reading

    /** Repeated by another node, or not provably heard from the one that wrote it. */
    data object Relayed : Reading

    /** Heard earlier, maybe somewhere else. */
    data object Old : Reading

    data object NoPosition : Reading

    data object VaguePosition : Reading
}

/** Where to put [packet] on the map, which takes a live LoRa reception straight from its sender and a good fix. */
fun readingOf(packet: MeshPacket, ownNode: Int, spreadFactor: Int, fix: Fix?, nowMillis: Long): Reading {
    val rssi = packet.rx_rssi ?: 0
    if (packet.from == ownNode) return Reading.NotHeard
    if (packet.via_mqtt || packet.transport_mechanism == MeshPacket.TransportMechanism.TRANSPORT_MQTT) return Reading.FromInternet
    if (rssi == 0 || !packet.cameOverLora()) return Reading.NotHeard
    if (!packet.isDirect()) return Reading.Relayed
    // A radio that does not know the time yet leaves it out. The packet is live all the same, because the ones that
    // were waiting come right after connecting and are not counted.
    val heardAt = packet.rx_time?.takeIf { it != 0 }
    if (heardAt != null) {
        val ageS = nowMillis / 1000 - (heardAt.toLong() and 0xFFFFFFFFL)
        if (ageS !in -MAX_CLOCK_LEAD_S..MAX_PACKET_AGE_S) return Reading.Old
    }
    if (fix == null || nowMillis - fix.timeMillis > MAX_FIX_AGE_MS) return Reading.NoPosition
    if (!fix.isPrecise) return Reading.VaguePosition
    return Reading.Placed(
        Sample(
            timeMillis = nowMillis,
            lat = fix.lat,
            lon = fix.lon,
            accuracyM = fix.accuracyM,
            rssi = rssi,
            snr = packet.rx_snr,
            marginDb = packet.rx_snr - snrLimit(spreadFactor),
        ),
    )
}

/**
 * Whether the sender itself transmitted what was heard. The first node to repeat a packet always takes one off its hop
 * limit and puts the last byte of its own number in relay_node. Firmware older than 2.3 sends no hop_start, which leaves
 * nothing to tell by.
 */
private fun MeshPacket.isDirect(): Boolean {
    if (hop_start == 0 || hop_limit != hop_start) return false
    // The firmware writes a last byte of 0 as 0xff, and radios older than 2.6 do not fill the field in.
    val sender = (from and 0xff).let { if (it == 0) 0xff else it }
    return relay_node == 0 || relay_node == sender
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
