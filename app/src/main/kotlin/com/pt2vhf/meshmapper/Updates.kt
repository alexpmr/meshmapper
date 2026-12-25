package com.pt2vhf.meshmapper

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.net.toUri
import com.pt2vhf.meshmapper.core.playVersionIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.Serializable
import java.net.HttpURLConnection
import java.net.URL

// Google's own update library is not free software, which does not go with the GPL of the Meshtastic SDK.
private const val CATALOG = "https://www.pt2vhf.com/update.php?product=meshmapper"
private const val PLAY = "com.android.vending"

/** What the site says about newer versions: [newer] is null when this one is the latest. */
data class Latest(val newer: String?) : Serializable

/** Null when it cannot be told now. */
suspend fun latestVersion(): Latest? = withContext(Dispatchers.IO) {
    val reply = try {
        val connection = URL(CATALOG).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        try {
            connection.inputStream.use { it.readBytes().decodeToString() }
        } finally {
            connection.disconnect()
        }
    } catch (e: IOException) {
        Log.i("Updates", "Could not look for a new version", e)
        return@withContext null
    }
    playVersionIn(reply)?.let { play -> Latest(play.name.takeIf { play.code > BuildConfig.VERSION_CODE }) }
}

fun Context.isFromPlay(): Boolean = PLAY == if (Build.VERSION.SDK_INT >= 30) {
    packageManager.getInstallSourceInfo(packageName).installingPackageName
} else {
    @Suppress("DEPRECATION")
    packageManager.getInstallerPackageName(packageName)
}

fun Context.openPlay() {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, "market://details?id=$packageName".toUri()))
    } catch (_: ActivityNotFoundException) {
        startActivity(Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$packageName".toUri()))
    }
}
