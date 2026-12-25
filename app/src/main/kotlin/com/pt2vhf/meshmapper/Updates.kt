package com.pt2vhf.meshmapper

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.net.toUri
import com.pt2vhf.meshmapper.core.Release
import com.pt2vhf.meshmapper.core.releaseIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

// What is merged to main goes to Google Play by itself, so main's build script says what the newest version is. Google's
// own update library is not free software, which does not go with the GPL of the Meshtastic SDK.
private const val NEWEST = "https://raw.githubusercontent.com/alexpmr/meshmapper/main/app/build.gradle.kts"
private const val PLAY = "com.android.vending"

/** A version newer than this one, or null when there is none or it cannot be told now. */
suspend fun newerRelease(): Release? = withContext(Dispatchers.IO) {
    val script = try {
        val connection = URL(NEWEST).openConnection() as HttpURLConnection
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
    releaseIn(script)?.takeIf { it.code > BuildConfig.VERSION_CODE }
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
