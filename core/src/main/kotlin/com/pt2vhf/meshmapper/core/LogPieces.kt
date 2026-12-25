package com.pt2vhf.meshmapper.core

import org.meshtastic.proto.LogRecord
import java.io.IOException

private const val MAX_RECORD_BYTES = 512

/**
 * Puts together the records of the radio's log. A radio with the nRF52 chip splits one that does not fit in a Bluetooth
 * notification over the next ones, with nothing to mark it.
 */
class LogPieces {
    private var pending = ByteArray(0)

    /** The line that [piece] completes, or null when there is none yet. */
    fun add(piece: ByteArray): String? {
        val whole = pending + piece
        val line = lineIn(whole) ?: if (pending.isEmpty()) null else lineIn(piece)
        pending = when {
            line != null -> ByteArray(0)
            whole.size <= MAX_RECORD_BYTES -> whole
            else -> piece
        }
        return line
    }

    private fun lineIn(bytes: ByteArray): String? = try {
        LogRecord.ADAPTER.decode(bytes).message.ifEmpty { null }
    } catch (_: IOException) {
        null
    }
}

// The start of the node's name for the person, then the end of its Bluetooth address.
private val radioName = Regex(""".+_[0-9a-f]{4}""")

/** Whether the firmware would give a radio this Bluetooth [name]. */
fun isRadioName(name: String?) = name != null && radioName.matches(name)
