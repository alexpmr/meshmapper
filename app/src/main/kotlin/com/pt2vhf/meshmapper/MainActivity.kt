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
import androidx.annotation.StringRes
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

private const val PRIVACY_URL = "https://www.pt2vhf.com/privacidade-meshmapper"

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
        if (savedInstanceState == null && app.settings.share.value) UploadWorker.schedule(app, restart = true)
        // Android may have closed the screen of a recording that goes on; coming back to it is not a start.
        val starting = !RecorderService.state.value.running
        setContent {
            var splash by rememberSaveable { mutableStateOf(starting) }
            MaterialTheme(colorScheme = colors) {
                Surface(Modifier.fillMaxSize().then(if (splash) Modifier.clearAndSetSemantics {} else Modifier)) {
                    // Already there under the opening screen, so that the radio and the map are ready sooner.
                    MainScreen(app, covered = splash, ::setShare, ::quit)
                }
                if (splash) Splash(onEnd = { splash = false })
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

/** What the person accepts before the first use, in this order. Google Play wants the location one on its own. */
private enum class Notice { RADIO, LOCATION }

/** What to open once the permissions are granted. */
private enum class Next { RADIOS, RECORD }

@Composable
private fun MainScreen(app: MapperApp, covered: Boolean, setShare: (Boolean) -> Unit, quit: () -> Unit) {
    val context = LocalContext.current
    val recorder by RecorderService.state.collectAsStateWithLifecycle()
    val radio by app.settings.radio.collectAsStateWithLifecycle()
    val knownRadios by app.settings.knownRadios.collectAsStateWithLifecycle()
    val share by app.settings.share.collectAsStateWithLifecycle()
    val accepted by app.settings.accepted.collectAsStateWithLifecycle()
    val coverage by remember { coverage(app.store) }.collectAsStateWithLifecycle(Coverage())

    var next by rememberSaveable { mutableStateOf(Next.RADIOS) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var notice by rememberSaveable { mutableStateOf(if (app.settings.accepted.value) null else Notice.RADIO) }
    var newer by remember { mutableStateOf<String?>(null) }
    var checked by rememberSaveable { mutableStateOf(false) }
    var configuring by rememberSaveable { mutableStateOf(false) }
    var denied by rememberSaveable { mutableStateOf(false) }
    var quitting by rememberSaveable { mutableStateOf(false) }
    var autoStarted by rememberSaveable { mutableStateOf(false) }
    var located by remember { mutableStateOf(context.has(ACCESS_FINE_LOCATION)) }

    fun proceed(to: Next) = when {
        to == Next.RADIOS -> choosing = true
        else -> RecorderService.start(context)
    }

    val permissions = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        located = context.has(ACCESS_FINE_LOCATION)
        if (required.all(context::has)) proceed(next) else denied = true
    }

    fun request(to: Next) {
        next = to
        if (!app.settings.accepted.value) {
            notice = Notice.RADIO
            return
        }
        if (required.all(context::has)) proceed(to) else permissions.launch(requested.toTypedArray())
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) {
        if (autoStarted) return@LaunchedEffect
        val ready = app.settings.knownRadios.value.isNotEmpty() && accepted && required.all(context::has)
        // Android lets a recording that uses the location start only while the app is on screen.
        lifecycle.withResumed { if (ready && !recorder.running) RecorderService.start(context) }
        autoStarted = true
    }
    LaunchedEffect(Unit) {
        if (checked) return@LaunchedEffect
        newer = newerVersion()
        checked = true
    }
    BackHandler { quitting = true }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            CoverageMap(coverage.geoJson, located, recorder.hasFix, Modifier.fillMaxSize())
            FilledIconButton(
                onClick = { configuring = true },
                modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp).size(48.dp),
                colors = IconButtonDefaults.filledIconButtonColors(MaterialTheme.colorScheme.surface, Color.White),
            ) {
                Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.settings))
            }
        }
        Column(
            Modifier.navigationBarsPadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Legend()
            Text(statusText(recorder), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.counts, coverage.counts.total, coverage.counts.queued))
            if (recorder.phase == Phase.CONNECTED || recorder.last != null) Text(lastText(recorder.last))
            when {
                recorder.running -> Button(onClick = { RecorderService.stop(context) }) {
                    Text(stringResource(R.string.stop))
                }

                radio == null -> Button(onClick = { request(Next.RADIOS) }) { Text(stringResource(R.string.choose_radio)) }

                else -> Button(onClick = { request(Next.RECORD) }) { Text(stringResource(R.string.start)) }
            }
            Text(radio?.let { it.name ?: it.address }.orEmpty(), style = MaterialTheme.typography.bodySmall)
            Version()
            Text(stringResource(R.string.trademark), style = MaterialTheme.typography.labelSmall)
        }
    }

    if (choosing) {
        RadioDialog(
            onPick = {
                app.settings.setRadio(it)
                // Choosing a radio by hand reads its settings again, in case they changed while the app was closed.
                app.settings.setLogSetup(it.address, null)
                choosing = false
                request(Next.RECORD)
            },
            onDismiss = { choosing = false },
        )
    }
    when (notice.takeIf { !covered }) {
        Notice.RADIO -> NoticeDialog(
            R.string.radio_notice_title,
            R.string.radio_notice_text,
            R.string.go_on,
            onAccept = { notice = Notice.LOCATION },
            onDismiss = { notice = null },
        )

        // Android's own location question comes right after this one.
        Notice.LOCATION -> NoticeDialog(
            R.string.location_notice_title,
            R.string.location_notice_text,
            R.string.accept,
            onAccept = {
                notice = null
                app.settings.accept()
                request(if (radio == null) Next.RADIOS else Next.RECORD)
            },
            onDismiss = { notice = null },
        )

        null -> Unit
    }
    if (configuring) {
        SettingsDialog(
            // One chosen for the first time is not among the known ones until it connects.
            radios = (knownRadios + listOfNotNull(radio)).distinctBy { it.address }.sortedBy { it.name ?: it.address },
            chosen = radio,
            canForget = {
                // Until one connects, the recording may still try any of them.
                !recorder.running || recorder.phase == Phase.CONNECTED && it != radio
            },
            onUse = {
                configuring = false
                if (!recorder.running || it != radio) {
                    app.settings.setRadio(it)
                    request(Next.RECORD)
                }
            },
            onForget = { app.settings.forgetRadio(it.address) },
            onSearch = {
                configuring = false
                request(Next.RADIOS)
            },
            share = share,
            setShare = setShare,
            onDismiss = { configuring = false },
        )
    }
    newer?.takeIf { accepted && !covered }?.let { version ->
        AlertDialog(
            onDismissRequest = { newer = null },
            title = { Text(stringResource(R.string.update_title)) },
            text = {
                val byHand = if (context.isFromPlay()) "" else stringResource(R.string.update_by_hand)
                Text(stringResource(R.string.update_text, version, BuildConfig.VERSION_NAME) + byHand)
            },
            confirmButton = {
                TextButton(onClick = {
                    newer = null
                    context.openPlay()
                }) { Text(stringResource(R.string.update_open)) }
            },
            dismissButton = { TextButton(onClick = { newer = null }) { Text(stringResource(R.string.not_now)) } },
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
        Phase.IN_USE -> R.string.status_in_use
        Phase.CONNECTING -> R.string.status_connecting
        Phase.RECONNECTING -> R.string.status_reconnecting
        Phase.FAILED -> R.string.status_failed
        Phase.CONNECTED -> if (state.hasFix) R.string.status_listening else R.string.status_waiting_gps
    },
)

@Composable
private fun lastText(last: Reading?) = when (last) {
    is Reading.Placed -> last.sample.signal?.let { signal ->
        val path = when (signal.hops) {
            null -> ""
            0 -> stringResource(R.string.path_direct)
            else -> stringResource(R.string.path_repeated)
        }
        stringResource(R.string.last_heard, signal.rssi, signal.snr) + path
    }.orEmpty()
    Reading.FromInternet -> stringResource(R.string.last_from_internet)
    Reading.Old -> stringResource(R.string.last_old)
    Reading.NoPosition -> stringResource(R.string.last_no_position)
    Reading.VaguePosition -> stringResource(R.string.last_vague_position)
    Reading.NotHeard, null -> stringResource(R.string.none_heard)
}

@Composable
private fun Version() {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.version, BuildConfig.VERSION_NAME),
            Modifier.alignByBaseline(),
            style = MaterialTheme.typography.bodySmall,
        )
        Text("(${BuildConfig.BUILT_ON})", Modifier.alignByBaseline(), fontSize = 9.sp)
    }
}

@Composable
private fun Legend() {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        for ((quality, label) in listOf(
            Quality.STRONG to R.string.legend_strong,
            Quality.FAIR to R.string.legend_fair,
            Quality.WEAK to R.string.legend_weak,
            Quality.SILENT to R.string.legend_silent,
        )) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(quality.color))
                Text(stringResource(label), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun NoticeDialog(
    @StringRes title: Int,
    @StringRes text: Int,
    @StringRes accept: Int,
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(text), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = onAccept) { Text(stringResource(accept)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.not_now)) } },
    )
}

@Composable
private fun SettingsDialog(
    radios: List<Radio>,
    chosen: Radio?,
    canForget: (Radio) -> Boolean,
    onUse: (Radio) -> Unit,
    onForget: (Radio) -> Unit,
    onSearch: () -> Unit,
    share: Boolean,
    setShare: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val links = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Section(R.string.radios)
                if (radios.isEmpty()) Text(stringResource(R.string.no_radios))
                for (radio in radios) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val picked = radio.address == chosen?.address
                        Row(
                            Modifier.weight(1f).selectable(picked, role = Role.RadioButton) { onUse(radio) }.padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = picked, onClick = null)
                            Column {
                                Text(radio.name ?: stringResource(R.string.unnamed_radio))
                                Text(radio.address, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        TextButton(onClick = { onForget(radio) }, enabled = canForget(radio)) {
                            Text(stringResource(R.string.forget))
                        }
                    }
                }
                TextButton(onClick = onSearch) { Text(stringResource(R.string.search_radio)) }
                HorizontalDivider()
                Section(R.string.public_map)
                Row(
                    Modifier.fillMaxWidth().toggleable(share, role = Role.Switch, onValueChange = setShare).padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.share), Modifier.weight(1f))
                    Switch(checked = share, onCheckedChange = null)
                }
                Text(stringResource(R.string.share_off), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { links.openUri(PRIVACY_URL) }) { Text(stringResource(R.string.privacy)) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun Section(@StringRes title: Int) = Text(
    stringResource(title),
    color = MaterialTheme.colorScheme.primary,
    style = MaterialTheme.typography.titleSmall,
)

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
