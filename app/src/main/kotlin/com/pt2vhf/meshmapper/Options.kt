package com.pt2vhf.meshmapper

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The settings about the map and about what happens while recording. */
@Composable
fun Options(app: MapperApp, camera: MapCamera) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val dark by app.settings.darkMap.on.collectAsStateWithLifecycle()
    val view by camera.view.collectAsStateWithLifecycle()
    val offline by app.offlineMaps.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { app.offlineMaps.refresh() }

    Section(R.string.map)
    SwitchRow(R.string.dark_map, dark, app.settings.darkMap::set)
    Text(stringResource(R.string.offline_text), style = MaterialTheme.typography.bodySmall)
    OfflineText(offline)
    if (offline.busy) {
        TextButton(onClick = app.offlineMaps::cancel) { Text(stringResource(R.string.cancel)) }
    } else {
        TextButton(onClick = { view?.let { (area, _) -> app.offlineMaps.download(area, mapStyle(dark)) } }, enabled = view != null) {
            Text(stringResource(R.string.offline_download))
        }
        if (offline.regions > 0) {
            TextButton(onClick = { app.offlineMaps.deleteAll() }) { Text(stringResource(R.string.offline_delete)) }
        }
    }
    HorizontalDivider()
    Section(R.string.while_mapping)
    for ((label, option) in listOf(
        R.string.screen_on to app.settings.screenOn,
        R.string.sound_heard to app.settings.soundHeard,
        R.string.sound_lost to app.settings.soundLost,
    )) {
        val on by option.on.collectAsStateWithLifecycle()
        SwitchRow(label, on, option::set)
    }
    Text(stringResource(R.string.sound_text), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun OfflineText(offline: OfflineState) {
    when (offline.download) {
        Download.NONE -> null
        Download.STARTING -> stringResource(R.string.offline_starting)
        Download.RUNNING -> stringResource(R.string.offline_progress, offline.percent)
        Download.WAITING -> stringResource(R.string.offline_waiting)
        Download.TOO_BIG -> stringResource(R.string.offline_too_big)
        Download.FAILED -> stringResource(R.string.offline_failed)
    }?.let { Text(it) }
    if (offline.regions > 0) {
        val date = DateTimeFormatter.ofPattern("dd/MM/yyyy").withZone(ZoneId.systemDefault())
        val size = Formatter.formatShortFileSize(LocalContext.current, offline.bytes)
        val oldest = date.format(Instant.ofEpochMilli(offline.oldestMillis))
        Text(pluralStringResource(R.plurals.offline_saved, offline.regions, offline.regions, size, oldest))
    }
}

@Composable
fun SwitchRow(@StringRes label: Int, on: Boolean, set: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = set).padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(stringResource(label), Modifier.weight(1f))
    Switch(checked = on, onCheckedChange = null)
}
