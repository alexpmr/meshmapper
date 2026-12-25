package com.pt2vhf.meshmapper

import android.app.Application
import org.maplibre.android.MapLibre

open class MapperApp : Application() {
    open val uploadUrl: String = BuildConfig.UPLOAD_URL
    val store by lazy { SampleStore(this) }
    val settings by lazy { Settings(this) }
    val offlineMaps by lazy { OfflineMaps(this) }

    override fun onCreate() {
        super.onCreate()
        startMap()
    }

    protected open fun startMap() {
        MapLibre.getInstance(this)
    }
}
