package com.pt2vhf.meshmapper.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class PlayVersion(val code: Int, val name: String)

/**
 * The version on Google Play according to the site's update.php, or null when the reply does not tell it.
 * The reply's own status and version are about files on the site, and this app has none there.
 */
fun playVersionIn(reply: String): PlayVersion? = runCatching {
    val play = Json.parseToJsonElement(reply).jsonObject["play"]?.jsonObject ?: return null
    PlayVersion(play.getValue("code").jsonPrimitive.int, play["version"]?.jsonPrimitive?.contentOrNull ?: return null)
}.getOrNull()
