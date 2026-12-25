package com.pt2vhf.meshmapper.core

/** Slower than this, the GPS wanders more than the phone moves, and the direction it gives means nothing. */
private const val MIN_SPEED_MPS = 1f

/** The way the phone is going, in degrees from the north. Standing still keeps the last one. */
class TravelDirection {
    var degrees = 0f
        private set

    /** Takes the direction and the speed of a position, null when it has none. */
    fun onPosition(bearing: Float?, speed: Float?): Float {
        if (bearing != null && speed != null && speed >= MIN_SPEED_MPS) degrees = bearing
        return degrees
    }
}
