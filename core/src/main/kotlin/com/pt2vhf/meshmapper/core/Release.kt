package com.pt2vhf.meshmapper.core

data class Release(val code: Int, val name: String)

private val code = Regex("""versionCode = (\d+)""")
private val name = Regex("""versionName = "([^"]+)"""")

/** The version that [buildScript], the app's own build.gradle.kts, releases. */
fun releaseIn(buildScript: String): Release? {
    val code = code.find(buildScript)?.groupValues?.get(1)?.toIntOrNull() ?: return null
    val name = name.find(buildScript)?.groupValues?.get(1) ?: return null
    return Release(code, name)
}
