package com.pt2vhf.meshmapper

import android.content.Context
import android.util.Log
import com.pt2vhf.meshmapper.core.Area
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition

// OpenFreeMap allows up to 3,000 tiles and 50 MB in each download that a person starts, with MapLibre's own downloader.
// The count here leaves out the few images of the relief.
private const val MAX_TILES = 2_900L
private const val MAX_BYTES = 50_000_000L

/** The closest zoom with tiles of its own; nearer than that, the map draws from these. */
private const val MAX_ZOOM = 14

enum class Download { NONE, STARTING, RUNNING, WAITING, TOO_BIG, FAILED }

data class OfflineState(
    val download: Download = Download.NONE,
    val percent: Int = 0,
    val regions: Int = 0,
    val bytes: Long = 0,
    /** When the oldest region was downloaded. */
    val oldestMillis: Long = 0,
) {
    val busy get() = download == Download.STARTING || download == Download.RUNNING || download == Download.WAITING
}

/** The maps kept for use without internet. Every call and callback is on the main thread. */
class OfflineMaps(private val context: Context) {
    private val manager by lazy { OfflineManager.getInstance(context) }
    private val _state = MutableStateFlow(OfflineState())
    val state: StateFlow<OfflineState> = _state.asStateFlow()

    /** The region being downloaded. */
    private var current: OfflineRegion? = null

    fun download(area: Area, style: String) {
        if (_state.value.busy) return
        if (area.tiles(MAX_ZOOM) > MAX_TILES) return finish(Download.TOO_BIG)
        _state.update { it.copy(download = Download.STARTING, percent = 0) }
        val bounds = LatLngBounds.from(area.north, area.east, area.south, area.west)
        val density = context.resources.displayMetrics.density
        val region = OfflineTilePyramidRegionDefinition(style, bounds, 0.0, MAX_ZOOM.toDouble(), density)
        manager.createOfflineRegion(
            region,
            System.currentTimeMillis().toString().toByteArray(),
            object : OfflineManager.CreateOfflineRegionCallback {
                override fun onCreate(offlineRegion: OfflineRegion) = follow(offlineRegion)

                override fun onError(error: String) {
                    Log.w("OfflineMaps", error)
                    finish(Download.FAILED)
                }
            },
        )
    }

    private fun follow(region: OfflineRegion) {
        current = region
        region.setObserver(object : OfflineRegion.OfflineRegionObserver {
            override fun onStatusChanged(status: OfflineRegionStatus) {
                // Reports already on their way still come after the region was given up.
                if (current !== region) return
                when {
                    status.isComplete -> {
                        region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                        finish(Download.NONE)
                    }

                    status.completedResourceSize > MAX_BYTES -> {
                        delete(region) {}
                        finish(Download.TOO_BIG)
                    }

                    // The total grows while the map's own files, which say what else is needed, are still coming.
                    status.isRequiredResourceCountPrecise && status.requiredResourceCount > 0 -> _state.update {
                        val percent = status.completedResourceCount * 100 / status.requiredResourceCount
                        it.copy(download = Download.RUNNING, percent = percent.toInt())
                    }
                }
            }

            override fun onError(error: OfflineRegionError) {
                Log.i("OfflineMaps", "${error.reason}: ${error.message}")
                // MapLibre tries again by itself, and the next piece that arrives changes this back.
                if (current === region) _state.update { it.copy(download = Download.WAITING) }
            }

            override fun mapboxTileCountLimitExceeded(limit: Long) = Unit
        })
        region.setDownloadState(OfflineRegion.STATE_ACTIVE)
    }

    private fun finish(download: Download) {
        current = null
        _state.update { it.copy(download = download) }
        refresh()
    }

    fun cancel() {
        val region = current ?: return
        delete(region) {}
        finish(Download.NONE)
    }

    /** Counts what is saved, and drops a download that was cut short when the app closed. */
    fun refresh() = list { regions ->
        var saved = 0
        var bytes = 0L
        var oldest = Long.MAX_VALUE
        var left = regions.size
        fun done() {
            if (--left <= 0) _state.update { it.copy(regions = saved, bytes = bytes, oldestMillis = oldest) }
        }
        if (regions.isEmpty()) done()
        for (region in regions) {
            region.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
                override fun onStatus(status: OfflineRegionStatus?) {
                    if (status?.isComplete == true) {
                        saved++
                        bytes += status.completedResourceSize
                        oldest = minOf(oldest, region.metadata.decodeToString().toLongOrNull() ?: oldest)
                    } else if (!_state.value.busy) {
                        delete(region) {}
                    }
                    done()
                }

                override fun onError(error: String?) = done()
            })
        }
    }

    fun deleteAll() = list { regions ->
        var left = regions.size
        for (region in regions) delete(region) { if (--left == 0) refresh() }
    }

    private fun delete(region: OfflineRegion, then: () -> Unit) {
        region.setDownloadState(OfflineRegion.STATE_INACTIVE)
        region.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
            override fun onDelete() = then()

            override fun onError(error: String) {
                Log.w("OfflineMaps", error)
                then()
            }
        })
    }

    private fun list(then: (List<OfflineRegion>) -> Unit) =
        manager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(offlineRegions: Array<OfflineRegion>?) = then(offlineRegions.orEmpty().toList())

            override fun onError(error: String) {
                Log.w("OfflineMaps", error)
            }
        })
}
