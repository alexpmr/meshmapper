package com.pt2vhf.meshmapper

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.BLUETOOTH_CONNECT
import android.Manifest.permission.BLUETOOTH_SCAN
import android.Manifest.permission.POST_NOTIFICATIONS
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import com.pt2vhf.meshmapper.core.CoverageGrid
import com.pt2vhf.meshmapper.core.Quality
import com.pt2vhf.meshmapper.core.Reading
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import org.meshtastic.sdk.transport.ble.BleScanner

private val colors = darkColorScheme(
    primary = Color(0xFF4ADE80),
    onPrimary = Color(0xFF052E16),
    background = Color(0xFF0B1220),
    surface = Color(0xFF0B1220),
)

private val required = buildList {
    add(ACCESS_FINE_LOCATION)
    if (Build.VERSION.SDK_INT >= 31) {
        add(BLUETOOTH_SCAN)
        add(BLUETOOTH_CONNECT)
    }
}

private val requested = buildList {
    addAll(required)
    add(ACCESS_COARSE_LOCATION)
    if (Build.VERSION.SDK_INT >= 33) add(POST_NOTIFICATIONS)
}

private fun Context.has(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PERMISSION_GRANTED

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as MapperApp
        if (savedInstanceState == null && app.settings.share.value == true) UploadWorker.schedule(app, restart = true)
        setContent {
            MaterialTheme(colorScheme = colors) {
                Surface(Modifier.fillMaxSize()) { MainScreen(app, ::setShare, ::quit) }
            }
        }
    }

    private fun setShare(on: Boolean) {
        val app = application as MapperApp
        app.settings.setShare(on)
        // Turning sharing off also withdraws what has not been sent yet.
        if (!on) lifecycleScope.launch(Dispatchers.IO) { app.store.unqueue() }
    }

    /** Without this, the recording would go on in the background and the app would stay in the recent ones. */
    private fun quit() {
        RecorderService.stop(this)
        finishAndRemoveTask()
    }
}

/** What to open once the permissions are granted. */
private enum class Next { RADIOS, RECORD }

@Composable
private fun MainScreen(app: MapperApp, setShare: (Boolean) -> Unit, quit: () -> Unit) {
    val context = LocalContext.current
    val recorder by RecorderService.state.collectAsStateWithLifecycle()
    val radio by app.settings.radio.collectAsStateWithLifecycle()
    val share by app.settings.share.collectAsStateWithLifecycle()
    val beside by app.settings.besideOfficialApp.collectAsStateWithLifecycle()
    val coverage by remember { coverage(app.store) }.collectAsStateWithLifecycle(Coverage())

    var next by rememberSaveable { mutableStateOf(Next.RADIOS) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(false) }
    var askingBeside by rememberSaveable { mutableStateOf(false) }
    var denied by rememberSaveable { mutableStateOf(false) }
    var quitting by rememberSaveable { mutableStateOf(false) }
    var autoStarted by rememberSaveable { mutableStateOf(false) }
    var located by remember { mutableStateOf(context.has(ACCESS_FINE_LOCATION)) }

    fun proceed(to: Next) = when {
        to == Next.RADIOS -> choosing = true
        share == null -> asking = true
        beside == null -> askingBeside = true
        else -> RecorderService.start(context)
    }

    val permissions = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        located = context.has(ACCESS_FINE_LOCATION)
        if (required.all(context::has)) proceed(next) else denied = true
    }

    fun request(to: Next) {
        next = to
        if (required.all(context::has)) proceed(to) else permissions.launch(requested.toTypedArray())
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) {
        // Only when nothing is left to ask, so that opening the app never puts up a dialog.
        if (autoStarted) return@LaunchedEffect
        val ready = app.settings.knownRadios.value.isNotEmpty() && share != null && beside != null && required.all(context::has)
        // Android lets a recording that uses the location start only while the app is on screen.
        lifecycle.withResumed { if (ready && !recorder.running) RecorderService.start(context) }
        autoStarted = true
    }
    BackHandler { quitting = true }

    Column(Modifier.fillMaxSize()) {
        CoverageMap(coverage.geoJson, located, recorder.hasFix, Modifier.weight(1f).fillMaxWidth())
        Column(
            Modifier.navigationBarsPadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Legend()
            Text(statusText(recorder), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.counts, coverage.counts.total, coverage.counts.queued))
            if (recorder.phase == Phase.CONNECTED || recorder.last != null) Text(lastText(recorder.last))
            Row(
                Modifier.fillMaxWidth().toggleable(share == true, role = Role.Switch) { on ->
                    // Turning it on goes through the explanation of what is sent.
                    if (on) asking = true else setShare(false)
                }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.share), Modifier.weight(1f))
                Switch(checked = share == true, onCheckedChange = null)
            }
            Row(
                Modifier.fillMaxWidth().toggleable(beside == true, enabled = !recorder.running, role = Role.Switch) { on ->
                    if (on) askingBeside = true else app.settings.setBesideOfficialApp(false)
                }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.beside), Modifier.weight(1f))
                Switch(checked = beside == true, onCheckedChange = null, enabled = !recorder.running)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                when {
                    recorder.running -> Button(onClick = { RecorderService.stop(context) }) {
                        Text(stringResource(R.string.stop))
                    }

                    radio == null -> Button(onClick = { request(Next.RADIOS) }) {
                        Text(stringResource(R.string.choose_radio))
                    }

                    else -> {
                        Button(onClick = { request(Next.RECORD) }) { Text(stringResource(R.string.start)) }
                        TextButton(onClick = { request(Next.RADIOS) }) { Text(stringResource(R.string.change_radio)) }
                    }
                }
            }
            Text(radio?.let { it.name ?: it.address }.orEmpty(), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.trademark), style = MaterialTheme.typography.labelSmall)
        }
    }

    if (choosing) {
        RadioDialog(
            onPick = {
                app.settings.setRadio(it)
                choosing = false
                request(Next.RECORD)
            },
            onDismiss = { choosing = false },
        )
    }
    if (asking) {
        // Asked by the start button the first time, and by the switch after that.
        val starting = share == null && next == Next.RECORD && radio != null && !recorder.running
        fun answer(on: Boolean) {
            asking = false
            setShare(on)
            if (starting) {
                if (beside == null) askingBeside = true else RecorderService.start(context)
            }
        }
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.share_title)) },
            text = { Text(stringResource(R.string.share_text)) },
            confirmButton = { TextButton(onClick = { answer(true) }) { Text(stringResource(R.string.share_yes)) } },
            dismissButton = { TextButton(onClick = { answer(false) }) { Text(stringResource(R.string.share_no)) } },
        )
    }
    if (askingBeside) {
        // Asked by the start button the first time, and by the switch after that.
        val starting = beside == null && next == Next.RECORD && radio != null && !recorder.running
        fun answer(on: Boolean) {
            askingBeside = false
            app.settings.setBesideOfficialApp(on)
            if (starting) RecorderService.start(context)
        }
        AlertDialog(
            onDismissRequest = { askingBeside = false },
            title = { Text(stringResource(R.string.beside_title)) },
            text = { Text(stringResource(R.string.beside_text), Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { answer(true) }) { Text(stringResource(R.string.beside_yes)) } },
            dismissButton = { TextButton(onClick = { answer(false) }) { Text(stringResource(R.string.beside_no)) } },
        )
    }
    if (quitting) {
        AlertDialog(
            onDismissRequest = { quitting = false },
            title = { Text(stringResource(R.string.quit_title)) },
            text = { Text(stringResource(if (recorder.running) R.string.quit_recording else R.string.quit_text)) },
            confirmButton = { TextButton(onClick = quit) { Text(stringResource(R.string.quit)) } },
            dismissButton = { TextButton(onClick = { quitting = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (denied) {
        AlertDialog(
            onDismissRequest = { denied = false },
            text = { Text(stringResource(R.string.permissions_needed)) },
            confirmButton = {
                TextButton(onClick = {
                    denied = false
                    val uri = Uri.fromParts("package", context.packageName, null)
                    context.startActivity(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, uri))
                }) { Text(stringResource(R.string.open_settings)) }
            },
            dismissButton = { TextButton(onClick = { denied = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun statusText(state: RecorderState) = stringResource(
    when (state.phase) {
        Phase.IDLE -> R.string.status_idle
        Phase.SEARCHING -> R.string.status_searching
        Phase.CONNECTING -> R.string.status_connecting
        Phase.RECONNECTING -> R.string.status_reconnecting
        Phase.FAILED -> state.problem ?: R.string.status_failed
        Phase.CONNECTED -> if (state.hasFix) R.string.status_listening else R.string.status_waiting_gps
    },
)

@Composable
private fun lastText(last: Reading?) = when (last) {
    is Reading.Placed -> stringResource(R.string.last_heard, last.sample.rssi, last.sample.snr)
    Reading.FromInternet -> stringResource(R.string.last_from_internet)
    Reading.Old -> stringResource(R.string.last_old)
    Reading.NoPosition -> stringResource(R.string.last_no_position)
    Reading.VaguePosition -> stringResource(R.string.last_vague_position)
    Reading.NotHeard, null -> stringResource(R.string.none_heard)
}

@Composable
private fun Legend() {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        for ((quality, label) in listOf(
            Quality.STRONG to R.string.legend_strong,
            Quality.FAIR to R.string.legend_fair,
            Quality.WEAK to R.string.legend_weak,
        )) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(quality.color))
                Text(stringResource(label), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun RadioDialog(onPick: (Radio) -> Unit, onDismiss: () -> Unit) {
    val found = remember { mutableStateMapOf<String, Radio>() }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        BleScanner.scan().catch { failed = true }.collect { radio ->
            // Some advertisements leave the name out; keep the one already seen.
            found[radio.address] = Radio(radio.address, radio.name ?: found[radio.address]?.name)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.choose_radio)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(if (failed) R.string.scan_failed else R.string.scanning))
                LazyColumn(Modifier.heightIn(max = 240.dp)) {
                    items(found.values.sortedBy { it.address }, key = { it.address }) { radio ->
                        Column(Modifier.fillMaxWidth().clickable { onPick(radio) }.padding(vertical = 12.dp)) {
                            Text(radio.name ?: stringResource(R.string.unnamed_radio))
                            Text(radio.address, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Text(stringResource(R.string.scan_hint), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

private class Coverage(val geoJson: String? = null, val counts: Counts = Counts())

/** The stored coverage, refreshed at most once a second while it changes. */
private fun coverage(store: SampleStore) = flow {
    val grid = CoverageGrid()
    var last = 0L
    store.version.collect {
        last = store.addTo(grid, last)
        emit(Coverage(grid.toGeoJson(), store.counts()))
        delay(1_000)
    }
}.flowOn(Dispatchers.IO)
