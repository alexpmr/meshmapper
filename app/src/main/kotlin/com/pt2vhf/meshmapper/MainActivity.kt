package com.pt2vhf.meshmapper

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.BLUETOOTH_CONNECT
import android.Manifest.permission.BLUETOOTH_SCAN
import android.Manifest.permission.POST_NOTIFICATIONS
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.graphics.Color.TRANSPARENT
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.withResumed
import com.pt2vhf.meshmapper.core.Area
import com.pt2vhf.meshmapper.core.CoverageGrid
import com.pt2vhf.meshmapper.core.Quality
import com.pt2vhf.meshmapper.core.Reading
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch

private const val CHECK_AGAIN_MS = 12 * 60 * 60_000L
private const val CHECK_RETRY_MS = 60_000L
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
            val darkMap by app.settings.darkMap.on.collectAsStateWithLifecycle()
            LaunchedEffect(splash, darkMap) {
                // The map is as dark as the person chose, and the opening screen and the panel dark, whatever the phone's theme.
                enableEdgeToEdge(
                    if (splash || darkMap) SystemBarStyle.dark(TRANSPARENT) else SystemBarStyle.light(TRANSPARENT, TRANSPARENT),
                    SystemBarStyle.dark(TRANSPARENT),
                )
            }
            val colorBlind by app.settings.colorBlind.on.collectAsStateWithLifecycle()
            CompositionLocalProvider(LocalPalette provides if (colorBlind) Palette.COLOR_BLIND else Palette.USUAL) {
                MaterialTheme(colorScheme = colors) {
                    Surface(Modifier.fillMaxSize().then(if (splash) Modifier.clearAndSetSemantics {} else Modifier)) {
                        // Already there under the opening screen, so that the radio and the map are ready sooner.
                        MainScreen(app, covered = splash, ::setShare, ::quit)
                    }
                    if (splash) Splash(onEnd = { splash = false })
                }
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

private enum class Insight { SIGNAL, STATS, HISTORY }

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
    var latest by rememberSaveable { mutableStateOf<Latest?>(null) }
    var checkedAt by rememberSaveable { mutableStateOf<Long?>(null) }
    var newer by rememberSaveable { mutableStateOf<String?>(null) }
    var configuring by rememberSaveable { mutableStateOf(false) }
    var insight by rememberSaveable { mutableStateOf<Insight?>(null) }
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
    val cabled = remember { HashMap<String, Long>() }
    LaunchedEffect(accepted) {
        if (!accepted) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            context.watchCable(cabled) { plugged ->
                val current = app.settings.radio.value
                if (plugged.address == current?.address && RecorderService.state.value.running) return@watchCable
                choosing = false
                app.settings.setRadio(plugged)
                request(Next.RECORD)
            }
        }
    }
    LaunchedEffect(Unit) {
        // A recording can keep the app open for days, so opening counts every time it comes back to the screen.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (checkedAt?.let { SystemClock.elapsedRealtime() - it < CHECK_AGAIN_MS } == true) return@repeatOnLifecycle
            // Without internet it asks again, less and less often, until it gets an answer.
            var wait = CHECK_RETRY_MS
            var found = latestVersion()
            while (found == null) {
                delay(wait)
                wait = (wait * 2).coerceAtMost(CHECK_AGAIN_MS)
                found = latestVersion()
            }
            checkedAt = SystemClock.elapsedRealtime()
            latest = found
            newer = found.newer
        }
    }
    val darkMap by app.settings.darkMap.on.collectAsStateWithLifecycle()
    val headingUp by app.settings.headingUp.on.collectAsStateWithLifecycle()
    val screenOn by app.settings.screenOn.on.collectAsStateWithLifecycle()
    val window = LocalView.current
    DisposableEffect(screenOn && recorder.running) {
        window.keepScreenOn = screenOn && recorder.running
        onDispose { window.keepScreenOn = false }
    }
    val privateAreas by app.settings.privateAreas.collectAsStateWithLifecycle()
    val camera = remember { MapCamera() }
    // The place on screen is often where the phone is, so nothing is asked before the notice is accepted.
    LaunchedEffect(accepted) {
        if (accepted) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { showPublicCoverage(camera) }
    }
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val insets = WindowInsets.safeDrawing
    BackHandler { quitting = true }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            CoverageMap(camera, coverage.geoJson, privateAreas, darkMap, headingUp, located, recorder.hasFix, Modifier.fillMaxSize())
            Column(
                Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MapButton(R.drawable.ic_settings, R.string.settings) { configuring = true }
                listOfNotNull(coverage.area, camera.publicArea).reduceOrNull(Area::plus)?.let { area ->
                    MapButton(R.drawable.ic_frame, R.string.frame) {
                        with(density) {
                            val edge = 16.dp.roundToPx()
                            // Room for these buttons, so that they cover no spot.
                            val side = 72.dp.roundToPx()
                            camera.frame(
                                area,
                                intArrayOf(
                                    insets.getLeft(density, direction) + side,
                                    insets.getTop(density) + edge,
                                    insets.getRight(density, direction) + side,
                                    edge,
                                ),
                            )
                        }
                    }
                }
                if (recorder.hasFix) MapButton(R.drawable.ic_my_location, R.string.my_location) { camera.follow() }
            }
            // At the other corner, as the space above the panel is too low for four in a column.
            Box(Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(12.dp)) {
                MapButton(
                    if (headingUp) R.drawable.ic_heading_up else R.drawable.ic_north_up,
                    if (headingUp) R.string.turn_north_up else R.string.turn_heading_up,
                ) {
                    app.settings.headingUp.set(!headingUp)
                    val now = if (headingUp) R.string.now_north_up else R.string.now_heading_up
                    Toast.makeText(context, now, Toast.LENGTH_SHORT).show()
                }
            }
        }
        Column(
            Modifier.navigationBarsPadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Legend()
            if (camera.publicArea != null) {
                Text(stringResource(R.string.legend_public), style = MaterialTheme.typography.labelMedium)
            }
            if (recorder.tests != null) Text(stringResource(R.string.legend_heard), style = MaterialTheme.typography.labelMedium)
            Text(statusText(recorder), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.counts, coverage.counts.total, coverage.counts.queued))
            conditionsText(recorder)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            recorder.tests?.takeIf { recorder.phase == Phase.CONNECTED }?.let { Text(testsText(it)) }
            if (!recorder.isPrivate && (recorder.phase == Phase.CONNECTED || recorder.last != null)) Text(lastText(recorder.last))
            when {
                recorder.running -> Button(onClick = { RecorderService.stop(context) }) {
                    Text(stringResource(R.string.stop))
                }

                radio == null -> Button(onClick = { request(Next.RADIOS) }) { Text(stringResource(R.string.choose_radio)) }

                else -> Button(onClick = { request(Next.RECORD) }) { Text(stringResource(R.string.start)) }
            }
            // Three buttons do not fit side by side on a narrow phone or with large text.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { insight = Insight.SIGNAL }) { Text(stringResource(R.string.my_signal)) }
                OutlinedButton(onClick = { insight = Insight.STATS }) { Text(stringResource(R.string.my_stats)) }
                OutlinedButton(onClick = { insight = Insight.HISTORY }) { Text(stringResource(R.string.history)) }
            }
            radio?.let { chosen ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(chosen.name ?: chosen.address, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { request(Next.RADIOS) }) { Text(stringResource(R.string.change_radio)) }
                }
            }
            Version()
            Text(stringResource(R.string.trademark), style = MaterialTheme.typography.labelSmall)
        }
    }

    if (choosing) {
        RadioDialog(
            onPick = {
                app.settings.setRadio(it)
                // Choosing a radio by hand reads its settings again, in case they changed while the app was closed. That
                // needs the radio to itself, so one in use goes on with the settings already known.
                if (it.isUsb || !context.isRadioInUse(it.address)) app.settings.setLogSetup(it.address, null)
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
    when (insight) {
        Insight.SIGNAL -> SignalDialog(app.store) { insight = null }
        Insight.STATS -> StatsDialog(app.store) { insight = null }
        Insight.HISTORY -> HistoryDialog(
            app.store,
            onShow = {
                insight = null
                camera.show(it.lat, it.lon)
            },
            onDismiss = { insight = null },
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
            latest = latest,
            options = { Options(app, camera) },
            onDismiss = { configuring = false },
        )
    }
    newer?.takeIf { accepted && !covered }?.let { version ->
        val fromPlay = remember { context.isFromPlay() }
        AlertDialog(
            onDismissRequest = { newer = null },
            title = { Text(stringResource(R.string.update_title)) },
            text = {
                val how = stringResource(if (fromPlay) R.string.update_play else R.string.update_by_hand)
                Text(stringResource(R.string.update_text, version, BuildConfig.VERSION_NAME) + "\n\n" + how)
            },
            confirmButton = {
                // Google Play cannot install over a copy with another signature, so there is nothing to open for it.
                TextButton(onClick = {
                    newer = null
                    if (fromPlay) context.openPlay()
                }) { Text(stringResource(if (fromPlay) R.string.update_open else R.string.close)) }
            },
            dismissButton = if (fromPlay) {
                { TextButton(onClick = { newer = null }) { Text(stringResource(R.string.not_now)) } }
            } else {
                null
            },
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
        Phase.CABLE -> R.string.status_cable
        Phase.CONNECTING -> R.string.status_connecting
        Phase.RECONNECTING -> R.string.status_reconnecting
        Phase.FAILED -> R.string.status_failed
        Phase.CONNECTED -> when {
            state.isPrivate -> R.string.status_private
            state.hasFix -> R.string.status_listening
            else -> R.string.status_waiting_gps
        }
    },
)

@Composable
private fun testsText(tests: Tests) = stringResource(R.string.tests, tests.sent, tests.heardBack) + when {
    !tests.canSend -> stringResource(R.string.tests_unavailable)
    tests.busy -> stringResource(R.string.tests_busy)
    else -> ""
}

/** How well the phone knows where it is and how much battery the radio has, as far as they are known. */
@Composable
private fun conditionsText(state: RecorderState): String? = listOfNotNull(
    state.accuracyM?.let { stringResource(R.string.gps_accuracy, it) },
    state.battery?.let { battery ->
        val percent = battery.percent
        when {
            percent == null -> stringResource(R.string.battery_external)
            battery.charging -> stringResource(R.string.battery_charging, percent)
            else -> stringResource(R.string.battery, percent)
        }
    },
).joinToString(" · ").ifEmpty { null }

@Composable
private fun lastText(last: Reading?) = when (last) {
    is Reading.Placed -> last.sample.signal?.let { signal ->
        stringResource(R.string.last_heard, signal.rssi, signal.snr) + pathText(signal)
    }.orEmpty()
    Reading.FromInternet -> stringResource(R.string.last_from_internet)
    Reading.Old -> stringResource(R.string.last_old)
    Reading.NoPosition -> stringResource(R.string.last_no_position)
    Reading.VaguePosition -> stringResource(R.string.last_vague_position)
    Reading.NotHeard, null -> stringResource(R.string.none_heard)
}

@Composable
private fun MapButton(@DrawableRes icon: Int, @StringRes label: Int, onClick: () -> Unit) {
    FilledIconButton(
        onClick = onClick,
        modifier = Modifier.size(48.dp),
        colors = IconButtonDefaults.filledIconButtonColors(MaterialTheme.colorScheme.surface, Color.White),
    ) {
        Icon(painterResource(icon), stringResource(label))
    }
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
    latest: Latest?,
    options: @Composable () -> Unit,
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
                SwitchRow(R.string.share, share, setShare)
                Text(stringResource(R.string.share_off), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { links.openUri(PRIVACY_URL) }) { Text(stringResource(R.string.privacy)) }
                HorizontalDivider()
                options()
                HorizontalDivider()
                Section(R.string.app_version)
                Version()
                Text(
                    when {
                        latest == null -> stringResource(R.string.update_unknown)
                        latest.newer == null -> stringResource(R.string.update_none)
                        else -> stringResource(R.string.update_available, latest.newer)
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
fun Section(@StringRes title: Int) = Text(
    stringResource(title),
    color = MaterialTheme.colorScheme.primary,
    style = MaterialTheme.typography.titleSmall,
)

@Composable
private fun RadioDialog(onPick: (Radio) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val found = remember { mutableStateMapOf<String, FoundRadio>() }
    var failed by remember { mutableStateOf(false) }
    var unknown by remember { mutableStateOf(emptyList<String>()) }
    val around = remember { mutableStateMapOf<String, Unit>() }
    LaunchedEffect(Unit) {
        // Android refuses a scan for a while after several in a row, and Bluetooth may be turned on later.
        val scan = scanAround().retryWhen { cause, _ ->
            Log.i("Radios", "The scan stopped", cause)
            failed = true
            delay(5_000)
            true
        }
        scan.collect { heard ->
            failed = false
            around[heard.address] = Unit
            val radio = heard.radio ?: return@collect
            // Some advertisements leave the name out; keep the one already seen.
            val name = radio.name ?: found[radio.address]?.radio?.name
            found[radio.address] = FoundRadio(Radio(radio.address, name), Link.NEARBY)
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            for (radio in context.radiosOfThisPhone()) {
                // One heard in the scan is free, unless some app has connected to it since.
                if (radio.link != Link.PAIRED || found[radio.radio.address]?.link != Link.NEARBY) found[radio.radio.address] = radio
            }
            val plugged = context.usbRadios().map { it.address }
            found.keys.filter { isUsbAddress(it) && it !in plugged }.forEach(found::remove)
            unknown = context.unknownUsbDevices()
            delay(2_000)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.choose_radio)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (failed) stringResource(R.string.scan_failed) else stringResource(R.string.scanning, around.size, found.values.count { it.link == Link.NEARBY }))
                val list = rememberLazyListState()
                LazyColumn(Modifier.weight(1f, fill = false), list) {
                    // Always first, also because the list holds on to its first item: without one that stays, a radio
                    // found later would come in above the part on screen, out of sight.
                    item(key = "cable") {
                        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                            Text(stringResource(R.string.usb_title))
                            val status = when {
                                found.values.any { it.link == Link.CABLE } -> stringResource(R.string.usb_found)
                                unknown.isNotEmpty() -> stringResource(R.string.usb_unknown, unknown.joinToString())
                                else -> stringResource(R.string.usb_none)
                            }
                            Text(status, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    items(found.values.inOrder(), key = { it.radio.address }) { (radio, link) ->
                        Column(Modifier.fillMaxWidth().clickable { onPick(radio) }.padding(vertical = 12.dp)) {
                            Text(radio.name ?: stringResource(R.string.unnamed_radio))
                            Text(radio.address, style = MaterialTheme.typography.bodySmall)
                            when (link) {
                                Link.NEARBY -> R.string.radio_nearby
                                Link.PAIRED -> R.string.radio_paired
                                Link.IN_USE -> R.string.radio_in_use
                                Link.CABLE -> R.string.radio_cable
                            }.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            for (hint in listOf(R.string.scan_missing, R.string.scan_hint)) {
                                Text(stringResource(hint), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                if (list.canScrollForward) Text(stringResource(R.string.scroll_more), color = MaterialTheme.colorScheme.primary)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

private class Coverage(val geoJson: String? = null, val area: Area? = null, val counts: Counts = Counts())

/** The stored coverage, refreshed at most once a second while it changes. */
private fun coverage(store: SampleStore) = flow {
    val grid = CoverageGrid()
    var last = 0L
    store.version.collect {
        last = store.addTo(grid, last)
        emit(Coverage(grid.toGeoJson(), grid.covered(), store.counts()))
        delay(1_000)
    }
}.flowOn(Dispatchers.IO)
