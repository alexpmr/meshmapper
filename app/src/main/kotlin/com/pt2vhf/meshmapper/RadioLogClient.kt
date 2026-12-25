package com.pt2vhf.meshmapper

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.util.Log
import com.juul.kable.Peripheral
import com.juul.kable.State
import com.juul.kable.toIdentifier
import com.pt2vhf.meshmapper.core.spreadFactor
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.proto.LogRecord
import org.meshtastic.sdk.AdminResult
import org.meshtastic.sdk.InMemoryStorageProvider
import org.meshtastic.sdk.RadioClient
import org.meshtastic.sdk.setSecurityConfig
import org.meshtastic.sdk.transport.ble.BleConstants
import org.meshtastic.sdk.transport.ble.BleResilience
import org.meshtastic.sdk.transport.ble.BleTransport
import java.io.IOException
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val RETRY_DELAY = 5.seconds
private val MAX_SILENCE = 2.minutes

/** What the log alone does not say about a radio, read once while no other app was using it. */
data class LogSetup(val ownNode: Int, val spreadFactor: Int)

fun radioClient(address: String): RadioClient = RadioClient.Builder()
    .transport(BleTransport(address, BleResilience(bondFirst = true, autoConnectFallback = true)))
    .storage(InMemoryStorageProvider())
    .autoSyncTimeOnConnect(true)
    .build()

/** Whether any app on this phone holds a connection to the radio. */
@SuppressLint("MissingPermission") // The activity starts the service only once Bluetooth is granted.
fun Context.isRadioInUse(address: String): Boolean =
    getSystemService(BluetoothManager::class.java).getConnectedDevices(BluetoothProfile.GATT).any { it.address == address }

/** Turns on the radio's debug log over Bluetooth, which restarts the radio unless it was already on. */
suspend fun setUpLog(address: String): LogSetup {
    val client = radioClient(address)
    try {
        client.connect()
        val config = client.configBundle.first { it != null }!!
        if (config.configs.firstNotNullOfOrNull { it.security }?.debug_log_api_enabled != true) {
            val result = client.admin.setSecurityConfig { newBuilder().debug_log_api_enabled(true).build() }
            if (result !is AdminResult.Success) {
                Log.w("RadioLog", "The radio did not accept the log setting: $result")
                throw RecorderProblem(R.string.problem_log_setup)
            }
        }
        return LogSetup(config.myInfo.my_node_num, config.configs.firstNotNullOfOrNull { it.lora }.spreadFactor())
    } finally {
        withContext(NonCancellable) { client.disconnect() }
    }
}

/**
 * Gives [onLine] each line of the radio's log until cancelled, reconnecting as needed. It only subscribes to
 * notifications: reading or writing the packet characteristics would take messages away from the official app.
 */
suspend fun followLog(address: String, onPhase: (Phase) -> Unit, onLine: suspend (String) -> Unit) {
    var waiting = false
    // After the first try, Android waits for the radio to come back into range.
    val peripheral = Peripheral(address.toIdentifier()) { autoConnectIf { waiting } }
    try {
        while (true) {
            try {
                peripheral.connect()
                onPhase(Phase.CONNECTED)
                peripheral.listen(onLine)
            } catch (e: RecorderProblem) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                Log.i("RadioLog", "Lost the radio", e)
            }
            waiting = true
            onPhase(Phase.RECONNECTING)
            peripheral.disconnect()
            delay(RETRY_DELAY)
        }
    } finally {
        withContext(NonCancellable) { peripheral.disconnect() }
        peripheral.close()
    }
}

/** Returns once the connection drops. */
private suspend fun Peripheral.listen(onLine: suspend (String) -> Unit) = coroutineScope {
    val records = launch {
        var heard = false
        val silence = launch {
            delay(MAX_SILENCE)
            if (!heard) throw RecorderProblem(R.string.problem_log_silent)
        }
        observe(BleConstants.LOGRADIO).collect { bytes ->
            heard = true
            silence.cancel()
            // A line longer than one notification arrives cut and does not decode.
            val record = try {
                LogRecord.ADAPTER.decode(bytes)
            } catch (_: IOException) {
                null
            }
            record?.let { onLine(it.message) }
        }
    }
    state.first { it is State.Disconnected }
    records.cancel()
}

/** Waits briefly, because Android takes a moment to let go of a connection that just ended. */
suspend fun Context.requireRadioFree(address: String) {
    withTimeoutOrNull(5.seconds) { while (isRadioInUse(address)) delay(500) }
    if (isRadioInUse(address)) throw RecorderProblem(R.string.problem_radio_in_use)
}
