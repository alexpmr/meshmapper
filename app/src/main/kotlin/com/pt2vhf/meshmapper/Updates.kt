package com.pt2vhf.meshmapper

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.net.toUri
import com.pt2vhf.meshmapper.core.playVersionIn
import java.io.Serializable

// Google's own update library is not free software, which does not go with the GPL of the Meshtastic SDK.
private const val PLAY = "com.android.vending"

/** What the site says about newer versions: [newer] is null when this one is the latest. */
data class Latest(val newer: String?) : Serializable

/** Null when it cannot be told now. */
suspend fun latestVersion(): Latest? = siteText("update.php?product=meshmapper")?.let(::playVersionIn)?.let { play ->
    Latest(play.name.takeIf { play.code > BuildConfig.VERSION_CODE })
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
