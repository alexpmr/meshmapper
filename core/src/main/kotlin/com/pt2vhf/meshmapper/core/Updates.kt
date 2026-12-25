package com.pt2vhf.meshmapper.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The version that the site's update.php announces in [reply], when it is newer than [current]. */
fun newerVersionIn(reply: String, current: String): String? = runCatching {
    val catalog = Json.parseToJsonElement(reply).jsonObject
    if (catalog["status"]?.jsonPrimitive?.contentOrNull != "available") return null
    catalog["version"]?.jsonPrimitive?.contentOrNull?.takeIf { compareVersions(it, current) > 0 }
}.getOrNull()

private fun compareVersions(a: String, b: String): Int {
    val left = a.split('.').map(String::toInt)
    val right = b.split('.').map(String::toInt)
    for (i in 0 until maxOf(left.size, right.size)) {
        val order = left.getOrElse(i) { 0 }.compareTo(right.getOrElse(i) { 0 })
        if (order != 0) return order
    }
    return 0
}
