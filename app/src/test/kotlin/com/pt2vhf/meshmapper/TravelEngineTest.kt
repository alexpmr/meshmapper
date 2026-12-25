package com.pt2vhf.meshmapper

import android.app.PendingIntent
import android.location.Location
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.location.engine.LocationEngine
import org.maplibre.android.location.engine.LocationEngineCallback
import org.maplibre.android.location.engine.LocationEngineRequest
import org.maplibre.android.location.engine.LocationEngineResult
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private typealias Callback = LocationEngineCallback<LocationEngineResult>

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [35])
class TravelEngineTest {
    private class Gps : LocationEngine {
        var listener: Callback? = null

        override fun getLastLocation(callback: Callback) = Unit
        override fun requestLocationUpdates(request: LocationEngineRequest, callback: Callback, looper: Looper?) {
            listener = callback
        }
        override fun requestLocationUpdates(request: LocationEngineRequest, pendingIntent: PendingIntent) = Unit
        override fun removeLocationUpdates(callback: Callback) {
            if (listener == callback) listener = null
        }
        override fun removeLocationUpdates(pendingIntent: PendingIntent) = Unit
    }

    @Test
    fun `keeps the direction of travel while stopped`() {
        val gps = Gps()
        val engine = TravelEngine(gps)
        val seen = mutableListOf<Float>()
        val callback = object : Callback {
            override fun onSuccess(result: LocationEngineResult) {
                seen += result.lastLocation!!.bearing
            }
            override fun onFailure(exception: Exception) = Unit
        }
        engine.requestLocationUpdates(LocationEngineRequest.Builder(1_000).build(), callback, null)
        fun at(bearing: Float?, speed: Float?) = gps.listener!!.onSuccess(
            LocationEngineResult.create(
                Location("gps").apply {
                    bearing?.let { this.bearing = it }
                    speed?.let { this.speed = it }
                },
            ),
        )
        at(90f, 15f)
        at(null, null)
        at(200f, 0.2f)
        at(180f, 10f)
        assertEquals(listOf(90f, 90f, 90f, 180f), seen)

        engine.removeLocationUpdates(callback)
        assertNull(gps.listener)
    }
}
