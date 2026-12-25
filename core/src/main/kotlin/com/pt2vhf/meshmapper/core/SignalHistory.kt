package com.pt2vhf.meshmapper.core

/** How long a reception still says how the signal is now. Nodes transmit rarely, so it takes a while. */
const val RECENT_MS = 15 * 60_000L

class Heard(val timeMillis: Long, val signal: Signal)

/** The receptions of one hour. */
data class HourSignal(val count: Int, val marginDb: Float)

/** One entry for each hour of the day, null where nothing was heard. */
fun byHour(heard: List<Heard>, hourOf: (Long) -> Int): List<HourSignal?> {
    val hours = heard.groupBy { hourOf(it.timeMillis) }
    return List(24) { hour -> hours[hour]?.let { HourSignal(it.size, averageMargin(it)) } }
}

/** The average margin of what was heard lately, in dB, or null when nothing was. */
fun recentMargin(heard: List<Heard>, nowMillis: Long): Float? =
    heard.filter { nowMillis - it.timeMillis in 0..RECENT_MS }.takeIf { it.isNotEmpty() }?.let(::averageMargin)

private fun averageMargin(heard: List<Heard>) = heard.map { it.signal.marginDb }.average().toFloat()

/** [stretches] counts the squares of about 550 m passed with the radio listening, and [heardStretches] those with a reception. */
data class Stats(
    val coveredM2: Double,
    val receptions: Int,
    val direct: Int,
    val repeated: Int,
    val stretches: Int,
    val heardStretches: Int,
)
