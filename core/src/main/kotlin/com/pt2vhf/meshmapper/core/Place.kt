package com.pt2vhf.meshmapper.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private const val M_PER_DEGREE = 111_320.0
private const val OUTLINE_POINTS = 48

/** Good enough for the short distances here. */
fun distanceM(lat: Double, lon: Double, otherLat: Double, otherLon: Double) =
    hypot((otherLat - lat) * M_PER_DEGREE, (otherLon - lon) * M_PER_DEGREE * cos(lat * PI / 180))

fun distanceM(a: Fix, b: Fix) = distanceM(a.lat, a.lon, b.lat, b.lon)

/** A circle on the ground where nothing is recorded, sent or transmitted. */
data class PrivateArea(val lat: Double, val lon: Double, val radiusM: Int) {
    fun has(lat: Double, lon: Double) = distanceM(this.lat, this.lon, lat, lon) <= radiusM

    /** Its edge, as a closed line of latitudes and longitudes. */
    fun outline(): List<Pair<Double, Double>> = (0..OUTLINE_POINTS).map { point ->
        val angle = 2 * PI * (point % OUTLINE_POINTS) / OUTLINE_POINTS
        lat + radiusM / M_PER_DEGREE * sin(angle) to
            lon + radiusM / (M_PER_DEGREE * cos(lat * PI / 180)) * cos(angle)
    }
}
