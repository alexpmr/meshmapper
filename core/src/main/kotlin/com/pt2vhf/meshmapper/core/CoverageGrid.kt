package com.pt2vhf.meshmapper.core

import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor

enum class Quality { SILENT, WEAK, FAIR, STRONG }

private const val CELL_LAT = 0.0005 // about 55 m
private const val FAIR_MARGIN_DB = 5f
private const val STRONG_MARGIN_DB = 12f

/** The corners of an area, in degrees. */
data class Area(val south: Double, val west: Double, val north: Double, val east: Double) {
    operator fun plus(other: Area) = Area(
        minOf(south, other.south),
        minOf(west, other.west),
        maxOf(north, other.north),
        maxOf(east, other.east),
    )
}

/** Keeps the clearest reading in each square of about 55 m, at the place where it was taken. Not thread-safe. */
class CoverageGrid {
    private data class Cell(val row: Long, val col: Long)

    private class Spot(val lat: Double, val lon: Double, val marginDb: Float?)

    private val best = HashMap<Cell, Spot>()

    val size get() = best.size

    /** [marginDb] is null for a place where nothing was heard, which gives way to any reading. */
    fun add(lat: Double, lon: Double, marginDb: Float?) {
        val row = floor(lat / CELL_LAT).toLong()
        val cell = Cell(row, floor(lon / lonStep(row)).toLong())
        val known = best[cell]
        if (known == null || (marginDb != null && marginDb > (known.marginDb ?: Float.NEGATIVE_INFINITY))) best[cell] = Spot(lat, lon, marginDb)
    }

    /** The smallest area with every place where something was heard; null when there is none. */
    fun covered(): Area? {
        val heard = best.values.filter { it.marginDb != null }
        if (heard.isEmpty()) return null
        return Area(heard.minOf { it.lat }, heard.minOf { it.lon }, heard.maxOf { it.lat }, heard.maxOf { it.lon })
    }

    /** GeoJSON points with a `quality`, and in `stretch` how much larger the map draws a metre there than at the equator. */
    fun toGeoJson(): String = best.values.joinToString(
        separator = ",",
        prefix = """{"type":"FeatureCollection","features":[""",
        postfix = "]}",
    ) { spot ->
        String.format(
            Locale.ROOT,
            """{"type":"Feature","properties":{"quality":"%s","stretch":%.4f},""" +
                """"geometry":{"type":"Point","coordinates":[%.6f,%.6f]}}""",
            qualityOf(spot.marginDb), 1 / cos(spot.lat * PI / 180).coerceAtLeast(0.01), spot.lon, spot.lat,
        )
    }

    // Taken from the row alone, so every square in a row lines up.
    private fun lonStep(row: Long): Double =
        CELL_LAT / cos((row + 0.5) * CELL_LAT * PI / 180).coerceAtLeast(0.01)
}

fun qualityOf(marginDb: Float?) = when {
    marginDb == null -> Quality.SILENT
    marginDb >= STRONG_MARGIN_DB -> Quality.STRONG
    marginDb >= FAIR_MARGIN_DB -> Quality.FAIR
    else -> Quality.WEAK
}
