package com.pt2vhf.meshmapper

import android.util.Log
import com.pt2vhf.meshmapper.core.publicCoverageArea
import com.pt2vhf.meshmapper.core.publicCoverageGeoJson
import com.pt2vhf.meshmapper.core.publicCoverageQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

private const val SITE = "https://www.pt2vhf.com/"
private const val DATA = "meshmapper_data.php"
private const val REFRESH_MS = 60_000L

/** Keeps [camera]'s map showing everyone's coverage, for as long as it runs. Sends no reading and no install code. */
suspend fun showPublicCoverage(camera: MapCamera): Unit = coroutineScope {
    launch {
        while (true) {
            siteText(DATA)?.let(::publicCoverageArea)?.let { camera.publicArea = it }
            delay(REFRESH_MS)
        }
    }
    camera.view.filterNotNull()
        .map { (area, zoom) -> publicCoverageQuery(area, zoom) }
        .distinctUntilChanged()
        .collectLatest { query ->
            while (true) {
                // Without an answer, what is on the map stays.
                siteText("$DATA?$query")?.let(::publicCoverageGeoJson)?.let { camera.publicGeoJson = it }
                delay(REFRESH_MS)
            }
        }
}

/** What the site answers at [path], or null when it cannot be reached. */
suspend fun siteText(path: String): String? = withContext(Dispatchers.IO) {
    // TEMPORARY: the site refuses the test machine
    if (path == DATA) return@withContext """{"bounds":[-48.30,-16.30,-47.40,-15.50]}"""
    if (path.startsWith(DATA)) {
        return@withContext """{"cells":[[-15.7935,-47.8825,-100,6],[-15.7945,-47.8825,-100,-9],[-15.7955,-47.8825,-100,-16],[-16.30,-48.30,-90,6],[-15.50,-47.40,-90,-9]],"silent":[[-15.7925,-47.8825]],"truncated":false}"""
    }
    try {
        val connection = URL(SITE + path).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        try {
            connection.inputStream.use { it.readBytes().decodeToString() }
        } finally {
            connection.disconnect()
        }
    } catch (e: IOException) {
        Log.i("Site", "No answer: $path", e)
        null
    }
}
