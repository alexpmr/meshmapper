package com.pt2vhf.meshmapper.core

import kotlin.math.log10
import kotlin.math.pow

/** How long a reception still says how the signal is now. Nodes transmit rarely, so it takes a while. */
const val RECENT_MS = 15 * 60_000L

/** Packets this much above the noise saturate the radio's SNR, which then says little about the noise. */
private const val NOISE_MAX_SNR_DB = 5f
private const val NOISE_MODERATE_DBM = -100f
private const val NOISE_LOUD_DBM = -90f

/** How long a noise reading still stands. It needs a packet weak enough, so it comes less often than a reception. */
private const val NOISE_RECENT_MS = 60 * 60_000L

class Heard(val timeMillis: Long, val signal: Signal)

/** The receptions of one hour. */
data class HourSignal(val count: Int, val marginDb: Float, val noiseDbm: Float?)

/** One entry for each hour of the day, null where nothing was heard. */
fun byHour(heard: List<Heard>, hourOf: (Long) -> Int): List<HourSignal?> {
    val hours = heard.groupBy { hourOf(it.timeMillis) }
    return List(24) { hour -> hours[hour]?.let { HourSignal(it.size, averageMargin(it), typicalNoise(it)) } }
}

/** The average margin of what was heard lately, in dB, or null when nothing was. */
fun recentMargin(heard: List<Heard>, nowMillis: Long): Float? =
    heard.filter { nowMillis - it.timeMillis in 0..RECENT_MS }.takeIf { it.isNotEmpty() }?.let(::averageMargin)

private fun averageMargin(heard: List<Heard>) = heard.map { it.signal.marginDb }.average().toFloat()

enum class Noise { QUIET, MODERATE, LOUD }

fun noiseLevelOf(dbm: Float) = when {
    dbm > NOISE_LOUD_DBM -> Noise.LOUD
    dbm > NOISE_MODERATE_DBM -> Noise.MODERATE
    else -> Noise.QUIET
}

/**
 * The noise under a packet, in dBm, or null when the packet was too strong to tell. The RSSI is the packet and the noise
 * together, and the SNR is how one compares to the other.
 */
fun noiseUnder(signal: Signal): Float? =
    if (signal.snr > NOISE_MAX_SNR_DB) null else signal.rssi - 10 * log10(1 + 10f.pow(signal.snr / 10))

/** The noise lately, in dBm, or null when no packet told it. */
fun recentNoise(heard: List<Heard>, nowMillis: Long): Float? =
    typicalNoise(heard.filter { nowMillis - it.timeMillis in 0..NOISE_RECENT_MS })

/** The middle one, so that a burst of interference does not stand for the whole time. */
private fun typicalNoise(heard: List<Heard>) =
    heard.mapNotNull { noiseUnder(it.signal) }.sorted().let { it.getOrNull(it.size / 2) }

/** [stretches] counts the squares of about 550 m passed with the radio listening, and [heardStretches] those with a reception. */
data class Stats(
    val coveredM2: Double,
    val receptions: Int,
    val direct: Int,
    val repeated: Int,
    val stretches: Int,
    val heardStretches: Int,
)
