package com.pt2vhf.meshmapper.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.roundToLong

/** The most samples the site takes in one request. */
const val UPLOAD_BATCH = 200

@Serializable
private class Batch(
    val schema: Int,
    @SerialName("install_id") val installId: String,
    @SerialName("app_version") val appVersion: String,
    val samples: List<Item>,
)

@Serializable
private class Item(
    val t: Long,
    val lat: Double,
    val lon: Double,
    val acc: Double,
    // What is null stays out of the JSON.
    val rssi: Int? = null,
    val snr: Double? = null,
    val preset: String? = null,
    val hops: Int? = null,
    val silent: Boolean? = null,
)

fun uploadBody(installId: String, appVersion: String, samples: List<Sample>): String = Json.encodeToString(
    Batch(
        schema = 1,
        installId = installId,
        appVersion = appVersion,
        samples = samples.map {
            Item(
                t = it.timeMillis / 1000,
                lat = it.lat.rounded(1e5),
                lon = it.lon.rounded(1e5),
                acc = it.accuracyM.toDouble().rounded(10.0),
                rssi = it.signal?.rssi,
                snr = it.signal?.snr?.toDouble()?.rounded(100.0),
                preset = it.preset,
                hops = it.signal?.hops,
                silent = if (it.signal == null) true else null,
            )
        },
    ),
)

private fun Double.rounded(scale: Double) = (this * scale).roundToLong() / scale

enum class UploadResult {
    /** Stored by the site; leave the queue. */
    ACCEPTED,

    /** The site will never take this batch; leave the queue. */
    REFUSED,

    /** Keep the batch and try again later. */
    RETRY,
}

/** A 200 without `ok: true`, such as a hosting error page, is not an acknowledgement. */
fun uploadResult(status: Int, body: String): UploadResult = when (status) {
    200 -> if (isOk(body)) UploadResult.ACCEPTED else UploadResult.RETRY
    400, 413 -> UploadResult.REFUSED
    else -> UploadResult.RETRY
}

private fun isOk(body: String) = runCatching {
    Json.parseToJsonElement(body).jsonObject["ok"]?.jsonPrimitive?.booleanOrNull == true
}.getOrDefault(false)
