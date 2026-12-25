package com.pt2vhf.meshmapper.core

private const val SILENCE_MS = 10 * 60_000L
private const val SAME_PLACE_M = 75.0
private const val MAX_FIX_GAP_MS = 30_000L

/**
 * Tells when the phone has stayed in one place for ten minutes while the radio listened and heard nothing. Nodes
 * transmit rarely, so passing through a quiet place says nothing about it.
 */
class SilenceWatch {
    private var start: Fix? = null
    private var last: Fix? = null

    /** Anything the radio received, wanted or not, proves that a signal reaches this place. */
    @Synchronized
    fun onReception() {
        start = null
    }

    /** True when the silence at [fix] is long enough to record; the count then starts again. */
    @Synchronized
    fun onFix(fix: Fix, listening: Boolean): Boolean {
        val from = start
        val gap = fix.timeMillis - (last?.timeMillis ?: fix.timeMillis)
        last = fix
        if (!listening || !fix.isPrecise) {
            start = null
            return false
        }
        if (from == null || gap !in 0..MAX_FIX_GAP_MS || distanceM(from, fix) > SAME_PLACE_M) {
            start = fix
            return false
        }
        if (fix.timeMillis - from.timeMillis < SILENCE_MS) return false
        start = fix
        return true
    }
}
