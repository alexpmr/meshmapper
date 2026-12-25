package com.pt2vhf.meshmapper.core

import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor

enum class Quality { WEAK, FAIR, STRONG }

private const val CELL_LAT = 0.0005 // about 55 m
private const val FAIR_MARGIN_DB = 5f
private const val STRONG_MARGIN_DB = 12f

/** Groups readings into squares of about 55 m and keeps the clearest one in each. Not thread-safe. */
class CoverageGrid {
    private data class Cell(val row: Long, val col: Long)

    private val best = HashMap<Cell, Float>()

    val size get() = best.size

    fun add(lat: Double, lon: Double, marginDb: Float) {
        val row = floor(lat / CELL_LAT).toLong()
        best.merge(Cell(row, floor(lon / lonStep(row)).toLong()), marginDb, ::maxOf)
    }

    /** The squares as GeoJSON polygons with a `quality` property. */
    fun toGeoJson(): String = best.entries.joinToString(
        separator = ",",
        prefix = """{"type":"FeatureCollection","features":[""",
        postfix = "]}",
    ) { (cell, margin) ->
        val step = lonStep(cell.row)
        val s = cell.row * CELL_LAT
        val n = s + CELL_LAT
        val w = cell.col * step
        val e = w + step
        String.format(
            Locale.ROOT,
            """{"type":"Feature","properties":{"quality":"%s"},"geometry":{"type":"Polygon","coordinates":""" +
                "[[[%.6f,%.6f],[%.6f,%.6f],[%.6f,%.6f],[%.6f,%.6f],[%.6f,%.6f]]]}}",
            qualityOf(margin), w, s, e, s, e, n, w, n, w, s,
        )
    }

    // Taken from the row alone, so every square in a row lines up.
    private fun lonStep(row: Long): Double =
        CELL_LAT / cos((row + 0.5) * CELL_LAT * PI / 180).coerceAtLeast(0.01)
}

fun qualityOf(marginDb: Float) = when {
    marginDb >= STRONG_MARGIN_DB -> Quality.STRONG
    marginDb >= FAIR_MARGIN_DB -> Quality.FAIR
    else -> Quality.WEAK
}
