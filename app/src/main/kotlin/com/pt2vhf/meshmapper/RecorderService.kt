package com.pt2vhf.meshmapper

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.LocationManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import com.pt2vhf.meshmapper.core.Battery
import com.pt2vhf.meshmapper.core.CONNECT_SETTLE_MS
import com.pt2vhf.meshmapper.core.CUSTOM_PRESET
import com.pt2vhf.meshmapper.core.Cell
import com.pt2vhf.meshmapper.core.Fix
import com.pt2vhf.meshmapper.core.LoraSettings
import com.pt2vhf.meshmapper.core.Reading
import com.pt2vhf.meshmapper.core.Sample
import com.pt2vhf.meshmapper.core.SilenceWatch
import com.pt2vhf.meshmapper.core.batteryIn
import com.pt2vhf.meshmapper.core.presetSetIn
import com.pt2vhf.meshmapper.core.readingOf
import com.pt2vhf.meshmapper.core.receptionIn
import com.pt2vhf.meshmapper.core.settings
import com.pt2vhf.meshmapper.core.stretchOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.MeshPacket
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.RadioClient

enum class Phase { IDLE, SEARCHING, IN_USE, CONNECTING, CONNECTED, RECONNECTING, FAILED }

data class RecorderState(
    val phase: Phase = Phase.IDLE,
    val hasFix: Boolean = false,
    /** The latest packet from another radio since the recording began; null when none has come. */
    val last: Reading? = null,
    /** Of the latest GPS fix, in metres. */
    val accuracyM: Float? = null,
    /** The connected radio's; null until it tells. */
    val battery: Battery? = null,
) {
    val running get() = phase != Phase.IDLE && phase != Phase.FAILED
}

/** Keeps the radio connected and stores a reading for each packet it hears. It never sends anything to the mesh. */
class RecorderService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private val silence = SilenceWatch()
    private val sounds = Sounds()

    /** The LoRa settings in use while the radio is known to be listening, for judging a silence; null otherwise. */
    @Volatile
    private var listening: Listening? = null

    private class Listening(val lora: LoraSettings, val until: Long)

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val radios = (application as MapperApp).settings.radiosToTry()
        if (intent?.action == ACTION_STOP || radios.isEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }
        ServiceCompat.startForeground(
            this,
            1,
            notification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
        )
        // Started again while recording, it moves to the radio chosen since.
        val previous = job
        _state.value = RecorderState(Phase.CONNECTING)
        job = scope.launch {
            previous?.cancelAndJoin()
            listening = null
            _state.value = RecorderState(Phase.CONNECTING)
            try {
                record(radios)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Recorder", "Recording ended", e)
                _state.value = RecorderState(Phase.FAILED)
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        sounds.close()
        _state.update { if (it.phase == Phase.FAILED) it else RecorderState() }
        super.onDestroy()
    }

    private suspend fun record(radios: List<Radio>): Unit = coroutineScope {
        val fix = MutableStateFlow<Fix?>(null)
        launch {
            var passing: Cell? = null
            fixes().collect { new ->
                fix.value = new
                _state.update { it.copy(hasFix = new.isPrecise, accuracyM = new.accuracyM) }
                val lora = listening?.takeIf { SystemClock.elapsedRealtime() < it.until }?.lora
                val stretch = stretchOf(new.lat, new.lon)
                if (lora != null && new.isPrecise && stretch != passing) {
                    passing = stretch
                    withContext(Dispatchers.IO) { (application as MapperApp).store.addPassed(stretch) }
                }
                if (silence.onFix(new, lora != null)) {
                    store(Sample(new.timeMillis, new.lat, new.lon, new.accuracyM, lora?.preset, signal = null))
                }
            }
        }
        val settings = (application as MapperApp).settings
        var left = radios
        while (true) {
            if (left.size > 1) onPhase(Phase.SEARCHING)
            val radio = findRadio(left)
            onPhase(Phase.CONNECTING)
            var worked = false
            val onRadioPhase = { phase: Phase ->
                if (phase == Phase.CONNECTED && !worked) {
                    worked = true
                    settings.rememberRadio(radio)
                }
                onPhase(phase)
            }
            try {
                recordFrom(radio.address, fix, onRadioPhase)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                left = left - radio
                if (worked || left.isEmpty()) throw e
                Log.i("Recorder", "Trying the next radio", e)
            }
        }
    }

    private fun onPhase(phase: Phase) {
        val lost = _state.value.phase == Phase.CONNECTED && phase == Phase.RECONNECTING
        // The next radio has a battery of its own.
        _state.update { it.copy(phase = phase, battery = it.battery.takeIf { phase == Phase.CONNECTED || phase == Phase.RECONNECTING }) }
        if (lost && (application as MapperApp).settings.soundLost.on.value) sounds.lost()
    }

    /**
     * Follows the radio's log where it can, because every connected app gets the whole log, so it works with or without
     * the official app. A radio that gives no log is read packet by packet instead.
     */
    private suspend fun recordFrom(address: String, fix: StateFlow<Fix?>, onPhase: (Phase) -> Unit) {
        val settings = (application as MapperApp).settings
        val setup = settings.logSetup(address) ?: run {
            waitUntilFree(address, onPhase)
            setUpLog(address)?.also { settings.setLogSetup(address, it) }
        }
        if (setup != null) {
            try {
                var current: LogSetup = setup
                val onLogPhase = { phase: Phase ->
                    if (phase != Phase.CONNECTED) listening = null
                    onPhase(phase)
                }
                followLog(address, onLogPhase) { line ->
                    // Lines keep coming while the radio works, whether or not it hears anyone.
                    listening = Listening(current.lora, SystemClock.elapsedRealtime() + MAX_LOG_GAP_MS)
                    // A cut line may have been a reception.
                    if (line == null) return@followLog silence.onReception()
                    presetSetIn(line)?.takeIf { current.lora.preset != CUSTOM_PRESET && it != current.lora }?.let {
                        current = current.copy(lora = it)
                        settings.setLogSetup(address, current)
                    }
                    batteryIn(line)?.let(::onBattery)
                    receptionIn(line, System.currentTimeMillis())?.let { keep(it, current.ownNode, current.lora, fix.value) }
                }
            } catch (e: SilentLogException) {
                Log.i("Recorder", "The radio sends no log", e)
                // The setting may have been turned off or the radio reset, so the next start sets it up again.
                settings.setLogSetup(address, null)
            }
        }
        recordFromPackets(address, fix, onPhase)
    }

    /** Asks the person to disconnect the official app only if it stays, as Android takes a moment to let go of a radio. */
    private suspend fun waitUntilFree(address: String, onPhase: (Phase) -> Unit) {
        withTimeoutOrNull(5_000) { while (isRadioInUse(address)) delay(500) }
        if (!isRadioInUse(address)) return
        onPhase(Phase.IN_USE)
        while (isRadioInUse(address)) delay(1_000)
        onPhase(Phase.CONNECTING)
    }

    /** Needs the radio to itself: each packet goes to whichever app reads it first. */
    private suspend fun recordFromPackets(
        address: String,
        fix: StateFlow<Fix?>,
        onPhase: (Phase) -> Unit,
    ): Unit = coroutineScope {
        waitUntilFree(address, onPhase)
        val client = radioClient(address)
        val connectedAt = MutableStateFlow<Long?>(null)
        launch {
            client.connection.collect { connection ->
                // Reported here too when it comes after a good connection; ending the recording lets it be started again.
                if (connection is ConnectionState.Failed) throw connection.cause
                connectedAt.value = if (connection is ConnectionState.Connected) SystemClock.elapsedRealtime() else null
                phaseOf(connection)?.let(onPhase)
            }
        }
        launch {
            while (true) {
                delay(1_000)
                val lora = client.configBundle.value?.configs?.firstNotNullOfOrNull { it.lora }
                val settled = connectedAt.value?.let { SystemClock.elapsedRealtime() - it >= CONNECT_SETTLE_MS } == true
                listening = if (settled) Listening(lora.settings(), SystemClock.elapsedRealtime() + 5_000) else null
            }
        }
        // The raw stream also carries packets on channels the radio cannot decrypt, and those are coverage too.
        launch { client.fromRadio.collect { keep(it, client, connectedAt.value, fix.value) } }
        try {
            client.connect()
            awaitCancellation()
        } finally {
            withContext(NonCancellable) { client.disconnect() }
        }
    }

    private suspend fun keep(message: FromRadio, client: RadioClient, connectedAt: Long?, fix: Fix?) {
        val packet = message.packet ?: return
        val config = client.configBundle.value ?: return
        batteryIn(packet, config.myInfo.my_node_num)?.let(::onBattery)
        if (connectedAt == null || SystemClock.elapsedRealtime() - connectedAt < CONNECT_SETTLE_MS) return
        val lora = config.configs.firstNotNullOfOrNull { it.lora }.settings()
        keep(packet, config.myInfo.my_node_num, lora, fix)
    }

    private fun onBattery(battery: Battery) = _state.update { it.copy(battery = battery) }

    private suspend fun keep(packet: MeshPacket, ownNode: Int, lora: LoraSettings, fix: Fix?) {
        if ((packet.rx_rssi ?: 0) != 0) silence.onReception()
        val reading = readingOf(packet, ownNode, lora, fix, System.currentTimeMillis())
        if (reading == Reading.NotHeard) return
        _state.update { it.copy(last = reading) }
        if (reading !is Reading.Placed) return
        if ((application as MapperApp).settings.soundHeard.on.value) sounds.heard()
        store(reading.sample)
    }

    private suspend fun store(sample: Sample) {
        val app = application as MapperApp
        val share = app.settings.share.value
        withContext(Dispatchers.IO) { app.store.add(sample, queue = share) }
        if (share) UploadWorker.schedule(app)
    }

    @SuppressLint("MissingPermission") // The activity starts the service only once location is granted.
    private fun fixes(): Flow<Fix> = callbackFlow {
        val manager = getSystemService(LocationManager::class.java)
        val listener = LocationListenerCompat { location ->
            // The phone's clock can be set at any time, so the age comes from the monotonic one.
            val age = SystemClock.elapsedRealtime() - location.elapsedRealtimeNanos / 1_000_000
            if (location.hasAccuracy()) {
                trySend(Fix(location.latitude, location.longitude, location.accuracy, System.currentTimeMillis() - age))
            }
        }
        val request = LocationRequestCompat.Builder(2_000).setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY).build()
        LocationManagerCompat.requestLocationUpdates(
            manager,
            LocationManager.GPS_PROVIDER,
            request,
            ContextCompat.getMainExecutor(this@RecorderService),
            listener,
        )
        awaitClose { LocationManagerCompat.removeUpdates(manager, listener) }
    }

    private fun notification() = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_launcher_monochrome)
        .setContentTitle(getString(R.string.channel_name))
        .setOngoing(true)
        .setContentIntent(
            PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE),
        )
        .addAction(
            0,
            getString(R.string.stop),
            PendingIntent.getService(this, 0, intent(this).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE),
        )
        .build()
        .also {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW),
            )
        }

    companion object {
        private const val CHANNEL = "recording"
        private const val MAX_LOG_GAP_MS = 120_000L
        private const val ACTION_STOP = "stop"

        private val _state = MutableStateFlow(RecorderState())
        val state: StateFlow<RecorderState> = _state.asStateFlow()

        fun intent(context: Context) = Intent(context, RecorderService::class.java)

        fun start(context: Context) = ContextCompat.startForegroundService(context, intent(context))

        fun stop(context: Context) {
            context.stopService(intent(context))
        }
    }
}

/** Null where the state says nothing new to the person. */
private fun phaseOf(connection: ConnectionState): Phase? = when (connection) {
    is ConnectionState.Connected -> Phase.CONNECTED
    is ConnectionState.Reconnecting, is ConnectionState.DeviceSleeping -> Phase.RECONNECTING
    else -> null
}
