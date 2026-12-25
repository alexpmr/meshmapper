package com.pt2vhf.meshmapper

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.pt2vhf.meshmapper.core.UPLOAD_BATCH
import com.pt2vhf.meshmapper.core.UploadResult
import com.pt2vhf.meshmapper.core.uploadBody
import com.pt2vhf.meshmapper.core.uploadResult
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/** Sends the queue to the site, a batch at a time, until it is empty. */
class UploadWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val app = applicationContext as MapperApp
        // Also holds back what an earlier version queued, until the current notice is accepted.
        while (!isStopped && app.settings.accepted.value && app.settings.share.value) {
            val batch = app.store.queued(UPLOAD_BATCH)
            if (batch.isEmpty()) return Result.success()
            val body = uploadBody(app.settings.installId, BuildConfig.VERSION_NAME, batch.values.toList())
            val result = try {
                post(app.uploadUrl, body)
            } catch (_: IOException) {
                UploadResult.RETRY
            }
            if (result == UploadResult.RETRY) return Result.retry()
            app.store.unqueue(batch.keys.last())
        }
        return Result.success()
    }

    private fun post(url: String, body: String): UploadResult {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.doOutput = true
            // A redirect would turn the POST into a GET, whose 200 is not an acknowledgement.
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toByteArray()) }
            val status = connection.responseCode
            val reply = if (status == 200) connection.inputStream.use { it.readBytes().decodeToString() } else ""
            return uploadResult(status, reply)
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val NAME = "upload"

        /**
         * Sends what is queued in about half a minute, so readings go out in groups. An upload already waiting keeps
         * its turn unless [restart] is set, which drops the wait that failed attempts have built up.
         */
        fun schedule(context: Context, restart: Boolean = false) {
            val policy = if (restart) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
            val request = OneTimeWorkRequest.Builder(UploadWorker::class.java)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(30, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, policy, request)
        }
    }
}
