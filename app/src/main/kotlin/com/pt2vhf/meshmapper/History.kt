package com.pt2vhf.meshmapper

import android.content.Context
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshmapper.core.Sample
import com.pt2vhf.meshmapper.core.Signal
import com.pt2vhf.meshmapper.core.qualityOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val SHOWN = 300

/** What the radio heard, the newest first. [onShow] gets the reception that is tapped. */
@Composable
fun HistoryDialog(store: SampleStore, onShow: (Sample) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latest by remember { store.watch { latest(SHOWN).toList() } }.collectAsStateWithLifecycle(null)
    val save = rememberLauncherForActivityResult(CreateDocument("text/csv")) { file ->
        if (file != null) scope.export(context, store, file)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.history)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val shown = latest ?: return@Column
                if (shown.isEmpty()) return@Column Text(stringResource(R.string.history_none))
                Text(stringResource(R.string.history_text, SHOWN), style = MaterialTheme.typography.bodySmall)
                val time = remember { DateTimeFormatter.ofPattern("dd/MM HH:mm:ss").withZone(ZoneId.systemDefault()) }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(shown, key = { (id, _) -> id }) { (_, sample) -> Reception(sample, time) { onShow(sample) } }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        dismissButton = {
            TextButton(onClick = { save.launch("mesh-mapper-${LocalDate.now()}.csv") }, enabled = !latest.isNullOrEmpty()) {
                Text(stringResource(R.string.export))
            }
        },
    )
}

@Composable
private fun Reception(sample: Sample, time: DateTimeFormatter, onClick: () -> Unit) {
    val signal = sample.signal ?: return
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(12.dp).background(qualityOf(signal.marginDb).color, CircleShape))
        Column {
            Text(time.format(Instant.ofEpochMilli(sample.timeMillis)) + pathText(signal))
            Text(stringResource(R.string.history_signal, signal.rssi, signal.snr), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** How the packet came, to go after something else; empty when it is not known. */
@Composable
fun pathText(signal: Signal): String = when {
    signal.heardBack -> stringResource(R.string.path_heard_back)
    signal.hops == null -> ""
    signal.hops == 0 -> stringResource(R.string.path_direct)
    else -> stringResource(R.string.path_repeated)
}

private fun CoroutineScope.export(context: Context, store: SampleStore, file: Uri) = launch {
    val saved = withContext(Dispatchers.IO) {
        try {
            val out = context.contentResolver.openOutputStream(file, "wt") ?: return@withContext false
            out.bufferedWriter().use(store::writeCsv)
            true
        } catch (e: IOException) {
            Log.w("History", "Not exported", e)
            false
        }
    }
    Toast.makeText(context, if (saved) R.string.exported else R.string.export_failed, Toast.LENGTH_LONG).show()
}
