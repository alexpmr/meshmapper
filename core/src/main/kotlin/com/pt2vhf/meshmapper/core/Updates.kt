package com.pt2vhf.meshmapper.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The version on Google Play according to the site's update.php, when its code is above [currentCode].
 * The reply's own status and version are about files on the site, and this app has none there.
 */
fun newerVersionIn(reply: String, currentCode: Int): String? = runCatching {
    val play = Json.parseToJsonElement(reply).jsonObject["play"]?.jsonObject ?: return null
    if (play.getValue("code").jsonPrimitive.int <= currentCode) return null
    play["version"]?.jsonPrimitive?.contentOrNull
}.getOrNull()
