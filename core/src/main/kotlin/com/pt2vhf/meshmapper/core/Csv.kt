package com.pt2vhf.meshmapper.core

import java.time.Instant
import java.util.Locale

const val CSV_HEADER = "time_utc,lat,lon,accuracy_m,preset,rssi_dbm,snr_db,hops,heard_back\n"

/** One line of the exported table. A place where nothing was heard has no signal, and unknown values are left empty. */
fun csvLine(sample: Sample): String = String.format(
    Locale.ROOT,
    "%s,%.6f,%.6f,%.1f,%s,%s,%s,%s,%s\n",
    Instant.ofEpochMilli(sample.timeMillis),
    sample.lat,
    sample.lon,
    sample.accuracyM,
    sample.preset.orEmpty(),
    sample.signal?.rssi ?: "",
    sample.signal?.snr ?: "",
    sample.signal?.hops ?: "",
    sample.signal?.let { if (it.heardBack) 1 else 0 } ?: "",
)
