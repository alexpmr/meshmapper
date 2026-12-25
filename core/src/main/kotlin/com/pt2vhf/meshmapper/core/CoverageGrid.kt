package com.pt2vhf.meshmapper.core

import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

enum class Quality { SILENT, WEAK, FAIR, STRONG }

private const val CELL_LAT = 0.0005 // about 55 m
private const val TEST_LAT = 0.002 // about 220 m
private const val STRETCH_LAT = 0.005 // about 550 m
private const val MERCATOR_MAX_LAT = 85.05
private const val M_PER_DEGREE = 111_320.0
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

    /** How many map tiles cover it, from the whole world down to [maxZoom]. */
    fun tiles(maxZoom: Int): Long = (0..maxZoom).sumOf { zoom ->
        val across = 1L shl zoom
        fun column(lon: Double) = floor((lon + 180) / 360 * across).toLong().coerceIn(0, across - 1)
        fun row(lat: Double): Long {
            val radians = lat.coerceIn(-MERCATOR_MAX_LAT, MERCATOR_MAX_LAT) * PI / 180
            return floor((1 - ln(tan(radians) + 1 / cos(radians)) / PI) / 2 * across).toLong().coerceIn(0, across - 1)
        }
        (column(east) - column(west) + 1) * (row(south) - row(north) + 1)
    }
}

/** A square of the ground, by its place in a grid of them. */
data class Cell(val row: Long, val col: Long)

/** The square of about 550 m with this place in it, for telling how much of a route had a signal. */
fun stretchOf(lat: Double, lon: Double) = cellOf(lat, lon, STRETCH_LAT)

/** The square of about 220 m with this place in it, which one test signal stands for. */
fun testPlaceOf(lat: Double, lon: Double) = cellOf(lat, lon, TEST_LAT)

private fun cellOf(lat: Double, lon: Double, size: Double): Cell {
    val row = floor(lat / size).toLong()
    // Taken from the row alone, so every square in a row lines up.
    val lonStep = size / cos((row + 0.5) * size * PI / 180).coerceAtLeast(0.01)
    return Cell(row, floor(lon / lonStep).toLong())
}

/** Keeps the clearest reading in each square of about 55 m, at the place where it was taken. Not thread-safe. */
class CoverageGrid {
    private class Spot(val lat: Double, val lon: Double, val marginDb: Float?, val heardBack: Boolean)

    private val best = HashMap<Cell, Spot>()

    val size get() = best.size

    /** The ground of the squares where something was heard. */
    val coveredM2 get() = best.values.count { it.marginDb != null } * (CELL_LAT * M_PER_DEGREE).let { it * it }

    /**
     * [marginDb] is null for a place where nothing was heard, which gives way to any reading. [heardBack] tells that this
     * radio was heard too, and one such reading is enough for its square.
     */
    fun add(lat: Double, lon: Double, marginDb: Float?, heardBack: Boolean = false) {
        val cell = cellOf(lat, lon, CELL_LAT)
        val known = best[cell]
        val both = heardBack || known?.heardBack == true
        if (known == null || (marginDb != null && marginDb > (known.marginDb ?: Float.NEGATIVE_INFINITY))) {
            best[cell] = Spot(lat, lon, marginDb, both)
        } else if (both != known.heardBack) {
            best[cell] = Spot(known.lat, known.lon, known.marginDb, both)
        }
    }

    /** The smallest area with every place where something was heard; null when there is none. */
    fun covered(): Area? {
        val heard = best.values.filter { it.marginDb != null }
        if (heard.isEmpty()) return null
        return Area(heard.minOf { it.lat }, heard.minOf { it.lon }, heard.maxOf { it.lat }, heard.maxOf { it.lon })
    }

    /** GeoJSON points with a `quality`, whether this radio was `heard` there too, and in `stretch` how much larger the map draws a metre there than at the equator. */
    fun toGeoJson(): String = best.values.joinToString(
        separator = ",",
        prefix = """{"type":"FeatureCollection","features":[""",
        postfix = "]}",
    ) { spot ->
        String.format(
            Locale.ROOT,
            """{"type":"Feature","properties":{"quality":"%s","heard":%b,"stretch":%.4f},""" +
                """"geometry":{"type":"Point","coordinates":[%.6f,%.6f]}}""",
            qualityOf(spot.marginDb), spot.heardBack, 1 / cos(spot.lat * PI / 180).coerceAtLeast(0.01), spot.lon, spot.lat,
        )
    }
}

fun qualityOf(marginDb: Float?) = when {
    marginDb == null -> Quality.SILENT
    marginDb >= STRONG_MARGIN_DB -> Quality.STRONG
    marginDb >= FAIR_MARGIN_DB -> Quality.FAIR
    else -> Quality.WEAK
}
