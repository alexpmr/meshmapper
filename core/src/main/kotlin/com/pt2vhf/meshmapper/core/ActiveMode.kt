package com.pt2vhf.meshmapper.core

import okio.ByteString.Companion.toByteString
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Telemetry
import org.meshtastic.proto.ToRadio

private const val BROADCAST = -1
private const val MIN_INTERVAL_MS = 60_000L
private const val MIN_DISTANCE_M = 100.0
private const val ECHO_WAIT_MS = 30_000L
private const val BUSY_WINDOW_MS = 60_000L

// The share of the time from which the firmware too holds back what can wait.
private const val BUSY_SHARE = 0.25

// Keeps the test signals under 1% of the time on the slow presets.
private const val REST_PER_AIRTIME = 100

private val airtime = Regex("""Packet ([RT]X)(?: \(noise\?\) )?: (\d+)ms""")

/**
 * A test signal: telemetry with no measurement in it, which other radios repeat and then ignore. It may be repeated once
 * only, and hearing that repetition proves that someone heard this radio. Asking the others to answer instead would make
 * all of them transmit, and up to firmware 2.7 those answers travel the network.
 */
fun testSignal(id: Int, nowMillis: Long): ToRadio {
    val seconds = (nowMillis / 1000).toInt()
    val telemetry = Telemetry.ADAPTER.encode(Telemetry.Builder().time(seconds).build())
    return ToRadio.Builder().packet(
        MeshPacket.Builder().apply {
            this.id = id
            to = BROADCAST
            hop_limit = 1
            decoded(Data.Builder().portnum(PortNum.TELEMETRY_APP).payload(telemetry.toByteString()).build())
        }.build(),
    ).build()
}

/** Decides when the radio transmits a test signal, and recognises its repetition. Times come from any steady clock. */
class ActiveMode(heardBack: Collection<Cell>) {
    // A place that did not answer is tried again in another recording.
    private val tested = heardBack.toMutableSet()
    private val onAir = ArrayDeque<Pair<Long, Int>>()
    private var from: Fix? = null
    private var sentAt: Long? = null
    private var sentId = 0
    private var airtimeMs = 0
    private var answered = false

    /** Takes note of how busy the channel is, from what the radio logs about each transmission it makes or hears. */
    @Synchronized
    fun onLine(line: String, now: Long) {
        val (way, ms) = airtime.matchEntire(line.trim())?.destructured ?: return
        onAir.addLast(now to (ms.toIntOrNull() ?: return))
        if (way == "TX" && sentAt?.let { now - it < ECHO_WAIT_MS } == true) airtimeMs = maxOf(airtimeMs, ms.toInt())
    }

    @Synchronized
    fun isBusy(now: Long): Boolean {
        while (onAir.firstOrNull()?.let { (at, _) -> now - at > BUSY_WINDOW_MS } == true) onAir.removeFirst()
        return onAir.sumOf { (_, ms) -> ms } >= BUSY_SHARE * BUSY_WINDOW_MS
    }

    /** Whether to transmit at [fix]: the phone has moved, the place was not tested yet, and the channel has room. */
    @Synchronized
    fun wants(fix: Fix, now: Long): Boolean {
        if (!fix.isPrecise) return false
        val start = from ?: fix.also { from = it }
        if (distanceM(start, fix) < MIN_DISTANCE_M || testPlaceOf(fix.lat, fix.lon) in tested) return false
        val rest = maxOf(MIN_INTERVAL_MS, airtimeMs.toLong() * REST_PER_AIRTIME)
        return sentAt?.let { now - it < rest } != true && !isBusy(now)
    }

    @Synchronized
    fun onSent(id: Int, fix: Fix, now: Long) {
        from = fix
        sentAt = now
        sentId = id
        airtimeMs = 0
        answered = false
        tested += testPlaceOf(fix.lat, fix.lon)
    }

    /** Whether [packet] is the latest test signal, on its way back through someone who heard it. */
    @Synchronized
    fun isEcho(packet: MeshPacket, ownNode: Int, now: Long): Boolean =
        packet.from == ownNode && packet.id == sentId && sentAt?.let { now - it <= ECHO_WAIT_MS } == true

    /** True for the first echo of a signal, as several neighbours may repeat it. */
    @Synchronized
    fun onEcho(): Boolean = !answered.also { answered = true }
}
