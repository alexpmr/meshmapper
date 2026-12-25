package com.pt2vhf.meshmapper

import android.content.Context
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.sdk.transport.ble.BleScanner
import kotlin.time.Duration.Companion.seconds

/** How long the preferred radio has to show up before another one is taken. */
private val PREFERRED_WAIT = 10.seconds

/**
 * The first of [radios] that is in range, waiting until one is. With [shared], a radio that the official app holds
 * counts as in range, because it stops advertising while connected.
 */
suspend fun Context.findRadio(radios: List<Radio>, shared: Boolean): Radio {
    val preferred = radios.first()
    if (radios.size == 1) return preferred
    val seen = mutableSetOf<String>()
    if (shared) radios.map { it.address }.filterTo(seen) { isRadioInUse(it) }
    if (preferred.address !in seen) {
        withTimeoutOrNull(PREFERRED_WAIT) {
            BleScanner.scan().first {
                seen += it.address
                it.address == preferred.address
            }
        }
    }
    radios.firstOrNull { it.address in seen }?.let { return it }
    val found = BleScanner.scan().first { heard -> radios.any { it.address == heard.address } }
    return radios.first { it.address == found.address }
}
