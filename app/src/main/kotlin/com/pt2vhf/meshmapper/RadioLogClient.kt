package com.pt2vhf.meshmapper

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.util.Log
import com.juul.kable.Peripheral
import com.juul.kable.State
import com.juul.kable.toIdentifier
import com.pt2vhf.meshmapper.core.LoraSettings
import com.pt2vhf.meshmapper.core.settings
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

/** The radio stayed connected and sent no log at all: the setting is off, or its firmware was built without the log. */
class SilentLogException : Exception()

/** What the log alone does not say about a radio, read once while no other app was using it. */
data class LogSetup(val ownNode: Int, val lora: LoraSettings)

fun radioClient(address: String): RadioClient = RadioClient.Builder()
    .transport(BleTransport(address, BleResilience(bondFirst = true, autoConnectFallback = true)))
    .storage(InMemoryStorageProvider())
    .autoSyncTimeOnConnect(true)
    .build()

/** Whether any app on this phone holds a connection to the radio. */
@SuppressLint("MissingPermission") // The activity starts the service only once Bluetooth is granted.
fun Context.isRadioInUse(address: String): Boolean =
    getSystemService(BluetoothManager::class.java).getConnectedDevices(BluetoothProfile.GATT).any { it.address == address }

/**
 * Turns on the radio's debug log over Bluetooth, which restarts the radio unless it was already on. Null when the radio
 * refuses, as a managed one may.
 */
suspend fun setUpLog(address: String): LogSetup? {
    val client = radioClient(address)
    try {
        client.connect()
        val config = client.configBundle.first { it != null }!!
        if (config.configs.firstNotNullOfOrNull { it.security }?.debug_log_api_enabled != true) {
            val result = client.admin.setSecurityConfig { newBuilder().debug_log_api_enabled(true).build() }
            if (result !is AdminResult.Success) {
                Log.w("RadioLog", "The radio did not accept the log setting: $result")
                return null
            }
        }
        return LogSetup(config.myInfo.my_node_num, config.configs.firstNotNullOfOrNull { it.lora }.settings())
    } finally {
        withContext(NonCancellable) { client.disconnect() }
    }
}

/**
 * Gives [onLine] each line of the radio's log until cancelled, or null for one that arrived cut, reconnecting as needed. It only subscribes to
 * notifications: reading or writing the packet characteristics would take messages away from the official app.
 */
suspend fun followLog(address: String, onPhase: (Phase) -> Unit, onLine: suspend (String?) -> Unit) {
    var waiting = false
    // After the first try, Android waits for the radio to come back into range.
    val peripheral = Peripheral(address.toIdentifier()) { autoConnectIf { waiting } }
    try {
        while (true) {
            try {
                peripheral.connect()
                onPhase(Phase.CONNECTED)
                peripheral.listen(onLine)
            } catch (e: SilentLogException) {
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
private suspend fun Peripheral.listen(onLine: suspend (String?) -> Unit) = coroutineScope {
    val records = launch {
        var heard = false
        val silence = launch {
            delay(MAX_SILENCE)
            if (!heard) throw SilentLogException()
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
            onLine(record?.message)
        }
    }
    state.first { it is State.Disconnected }
    records.cancel()
}
