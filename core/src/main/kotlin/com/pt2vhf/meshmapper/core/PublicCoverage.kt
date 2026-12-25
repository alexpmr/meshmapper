package com.pt2vhf.meshmapper.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

private const val PUBLIC_CELL = 0.001
private const val PUBLIC_FINEST_ZOOM = 14
private const val PUBLIC_MAX_ZOOM = 17
private const val CELLS_PER_BLOCK = 50

// The public map has no spreading factor, so its colours take LongFast's, the preset radios come with.
private const val PUBLIC_SPREAD_FACTOR = 11

/**
 * What to ask meshmapper_data.php for a map showing [view] at [mapZoom], MapLibre's zoom. The area grows to whole blocks,
 * of about 5 km or more, so that small moves ask nothing new and the site never learns the exact place on screen.
 */
fun publicCoverageQuery(view: Area, mapZoom: Double): String {
    // The site counts zoom in tiles half the size of MapLibre's.
    val zoom = (mapZoom + 1).roundToInt().coerceIn(0, PUBLIC_MAX_ZOOM)
    val block = CELLS_PER_BLOCK * PUBLIC_CELL * (1 shl (PUBLIC_FINEST_ZOOM - zoom).coerceAtLeast(0))
    fun below(degrees: Double, min: Double) = (floor(degrees / block) * block).coerceAtLeast(min)
    fun above(degrees: Double, max: Double) = (ceil(degrees / block) * block).coerceAtMost(max)
    return String.format(
        Locale.ROOT,
        "z=%d&bbox=%.3f,%.3f,%.3f,%.3f",
        zoom, below(view.west, -180.0), below(view.south, -90.0), above(view.east, 179.999), above(view.north, 89.999),
    )
}

/** The areas in the site's [reply] as GeoJSON points with a `quality`, the clearest last; null when it is not an answer. */
fun publicCoverageGeoJson(reply: String): String? = runCatching {
    val data = Json.parseToJsonElement(reply).jsonObject
    val silent = data.getValue("silent").jsonArray.map { numbers(it) to Quality.SILENT }
    val heard = data.getValue("cells").jsonArray.map(::numbers).sortedBy { it[3] }
        .map { it to qualityOf(it[3].toFloat() - snrLimit(PUBLIC_SPREAD_FACTOR)) }
    (silent + heard).joinToString(",", """{"type":"FeatureCollection","features":[""", "]}") { (cell, quality) ->
        String.format(
            Locale.ROOT,
            """{"type":"Feature","properties":{"quality":"%s"},"geometry":{"type":"Point","coordinates":[%.6f,%.6f]}}""",
            quality, cell[1], cell[0],
        )
    }
}.getOrNull()

/** The area with the whole public coverage, from the site's totals; null when there is none or it is not an answer. */
fun publicCoverageArea(totals: String): Area? = runCatching {
    val data: JsonObject = Json.parseToJsonElement(totals).jsonObject
    val (west, south, east, north) = numbers(data.getValue("bounds"))
    Area(south, west, north, east)
}.getOrNull()

private fun numbers(element: JsonElement) = element.jsonArray.map { it.jsonPrimitive.double }
