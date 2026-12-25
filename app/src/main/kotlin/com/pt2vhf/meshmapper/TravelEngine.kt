package com.pt2vhf.meshmapper

import android.annotation.SuppressLint
import android.location.Location
import android.os.Looper
import com.pt2vhf.meshmapper.core.TravelDirection
import org.maplibre.android.location.engine.LocationEngine
import org.maplibre.android.location.engine.LocationEngineCallback
import org.maplibre.android.location.engine.LocationEngineRequest
import org.maplibre.android.location.engine.LocationEngineResult

/** The positions of [engine], each with the direction of travel. MapLibre takes one without a direction as going north. */
@SuppressLint("MissingPermission") // Used only once location is granted.
class TravelEngine(private val engine: LocationEngine) : LocationEngine by engine {
    private val direction = TravelDirection()
    private val callbacks = HashMap<LocationEngineCallback<LocationEngineResult>, LocationEngineCallback<LocationEngineResult>>()

    override fun getLastLocation(callback: LocationEngineCallback<LocationEngineResult>) = engine.getLastLocation(directed(callback))

    override fun requestLocationUpdates(
        request: LocationEngineRequest,
        callback: LocationEngineCallback<LocationEngineResult>,
        looper: Looper?,
    ) = engine.requestLocationUpdates(request, callbacks.getOrPut(callback) { directed(callback) }, looper)

    override fun removeLocationUpdates(callback: LocationEngineCallback<LocationEngineResult>) {
        callbacks.remove(callback)?.let(engine::removeLocationUpdates)
    }

    private fun directed(callback: LocationEngineCallback<LocationEngineResult>) =
        object : LocationEngineCallback<LocationEngineResult> {
            override fun onSuccess(result: LocationEngineResult) =
                callback.onSuccess(LocationEngineResult.create(result.locations.map(::directed)))

            override fun onFailure(exception: Exception) = callback.onFailure(exception)
        }

    private fun directed(location: Location) = Location(location).apply {
        bearing = direction.onPosition(bearing.takeIf { hasBearing() }, speed.takeIf { hasSpeed() })
    }
}
