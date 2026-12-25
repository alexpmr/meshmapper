package com.pt2vhf.meshmapper

import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshmapper.core.Heard
import com.pt2vhf.meshmapper.core.HourSignal
import com.pt2vhf.meshmapper.core.Noise
import com.pt2vhf.meshmapper.core.Quality
import com.pt2vhf.meshmapper.core.Stats
import com.pt2vhf.meshmapper.core.byHour
import com.pt2vhf.meshmapper.core.noiseLevelOf
import com.pt2vhf.meshmapper.core.qualityOf
import com.pt2vhf.meshmapper.core.recentMargin
import com.pt2vhf.meshmapper.core.recentNoise
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The margin that fills the chart; a stronger signal changes nothing in practice. */
private const val FULL_MARGIN_DB = 25f
private const val MIN_BAR = 0.06f

// What the noise chart spans, in dBm: a quiet place in the country, and one where little is heard.
private const val NOISE_FLOOR_DBM = -120f
private const val NOISE_TOP_DBM = -80f

private class Today(val now: Long, val heard: List<Heard>)

/** What [read] gives, again whenever the readings change, and at least twice a minute because time passes too. */
fun <T> SampleStore.watch(read: SampleStore.() -> T): Flow<T> = flow {
    while (true) {
        val seen = version.value
        emit(read())
        delay(1_000)
        withTimeoutOrNull(30_000) { version.first { it != seen } }
    }
}.flowOn(Dispatchers.IO)

@Composable
fun SignalDialog(store: SampleStore, onDismiss: () -> Unit) {
    val zone = remember { ZoneId.systemDefault() }
    val today by remember {
        store.watch { Today(System.currentTimeMillis(), heardSince(LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli())) }
    }.collectAsStateWithLifecycle(null)
    InsightDialog(R.string.my_signal, onDismiss) {
        val shown = today ?: return@InsightDialog
        val quality = recentMargin(shown.heard, shown.now)?.let(::qualityOf) ?: Quality.SILENT
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(20.dp).background(quality.color, RoundedCornerShape(10.dp)))
            Text(stringResource(quality.label), style = MaterialTheme.typography.headlineMedium)
        }
        Text(
            stringResource(if (quality == Quality.SILENT) R.string.signal_none_text else R.string.signal_now_text),
            style = MaterialTheme.typography.bodySmall,
        )
        shown.heard.lastOrNull()?.let { last ->
            val ago = DateUtils.getRelativeTimeSpanString(last.timeMillis, shown.now, DateUtils.MINUTE_IN_MILLIS)
            Text(stringResource(R.string.signal_last, ago, last.signal.rssi, last.signal.snr))
        }
        HorizontalDivider()
        Section(R.string.signal_today)
        if (shown.heard.isEmpty()) {
            Text(stringResource(R.string.signal_today_none))
        } else {
            val hours = byHour(shown.heard) { Instant.ofEpochMilli(it).atZone(zone).hour }
            DayChart(
                hours.mapIndexed { hour, signal ->
                    Bar(signal?.let { it.marginDb / FULL_MARGIN_DB }, qualityOf(signal?.marginDb).color, describe(hour, signal))
                },
            )
            Text(stringResource(R.string.signal_chart_text), style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()
            Section(R.string.noise)
            NoiseText(hours, recentNoise(shown.heard, shown.now))
        }
    }
}

@Composable
private fun NoiseText(hours: List<HourSignal?>, now: Float?) {
    if (now == null) {
        Text(stringResource(R.string.noise_unknown))
    } else {
        Text(stringResource(R.string.noise_now, now, stringResource(noiseLevelOf(now).label)))
    }
    if (hours.any { it?.noiseDbm != null }) {
        DayChart(
            hours.mapIndexed { hour, signal ->
                val dbm = signal?.noiseDbm
                if (dbm == null) {
                    Bar(null, Color.Transparent, stringResource(R.string.noise_hour_none, hour))
                } else {
                    val level = noiseLevelOf(dbm)
                    val height = (dbm - NOISE_FLOOR_DBM) / (NOISE_TOP_DBM - NOISE_FLOOR_DBM)
                    Bar(height, level.color, stringResource(R.string.noise_hour, hour, dbm, stringResource(level.label)))
                }
            },
        )
    }
    Text(stringResource(R.string.noise_text), style = MaterialTheme.typography.bodySmall)
}

private val Noise.label
    @StringRes get() = when (this) {
        Noise.QUIET -> R.string.noise_quiet
        Noise.MODERATE -> R.string.noise_moderate
        Noise.LOUD -> R.string.noise_loud
    }

private val Noise.color
    @Composable get() = when (this) {
        Noise.QUIET -> Quality.STRONG.color
        Noise.MODERATE -> Quality.FAIR.color
        Noise.LOUD -> Quality.WEAK.color
    }

/** An hour of the chart. [height] goes from 0 to 1, and is null when there is nothing to show. */
private class Bar(val height: Float?, val color: Color, val text: String)

/** A bar for each hour of the day, with the text of one of them under it. */
@Composable
private fun DayChart(bars: List<Bar>) {
    var picked by rememberSaveable { mutableStateOf<Int?>(null) }
    // Until one is picked, the latest hour with a bar is described.
    val hour = picked ?: bars.indexOfLast { it.height != null }
    Row(Modifier.fillMaxWidth().height(96.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        bars.forEachIndexed { index, bar ->
            Box(
                Modifier.weight(1f).fillMaxHeight()
                    .background(if (index == hour) Color.White.copy(alpha = 0.12f) else Color.Transparent)
                    .clickable { picked = index }
                    .semantics { contentDescription = bar.text },
                contentAlignment = Alignment.BottomCenter,
            ) {
                if (bar.height != null) {
                    Box(
                        Modifier.fillMaxWidth()
                            .fillMaxHeight(bar.height.coerceIn(MIN_BAR, 1f))
                            .background(bar.color, RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)),
                    )
                }
            }
        }
    }
    HorizontalDivider()
    Row(Modifier.fillMaxWidth()) {
        for (label in listOf(0, 6, 12, 18)) {
            Text(stringResource(R.string.hour, label), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
        }
    }
    Text(bars[hour].text)
}

@Composable
private fun describe(hour: Int, signal: HourSignal?): String =
    if (signal == null) {
        stringResource(R.string.signal_hour_none, hour)
    } else {
        stringResource(
            R.string.signal_hour,
            hour,
            stringResource(qualityOf(signal.marginDb).label),
            pluralStringResource(R.plurals.receptions, signal.count, signal.count),
        )
    }

private val Quality.label
    @StringRes get() = when (this) {
        Quality.STRONG -> R.string.signal_great
        Quality.FAIR -> R.string.signal_good
        Quality.WEAK -> R.string.signal_weak
        Quality.SILENT -> R.string.signal_none
    }

@Composable
fun StatsDialog(store: SampleStore, onDismiss: () -> Unit) {
    val stats by remember { store.watch { stats() } }.collectAsStateWithLifecycle(null)
    InsightDialog(R.string.my_stats, onDismiss) {
        stats?.let { StatsText(it) }
    }
}

@Composable
private fun StatsText(stats: Stats) {
    Figure(
        R.string.stats_area,
        if (stats.coveredM2 < 100_000) stringResource(R.string.square_metres, stats.coveredM2)
        else stringResource(R.string.square_kilometres, stats.coveredM2 / 1_000_000),
        stringResource(R.string.stats_area_text),
    )
    Figure(
        R.string.stats_receptions,
        stringResource(R.string.number, stats.receptions),
        stringResource(R.string.stats_receptions_text, stats.direct, stats.repeated),
    )
    Figure(
        R.string.stats_route,
        if (stats.stretches == 0) "—" else stringResource(R.string.percent, stats.heardStretches * 100 / stats.stretches),
        if (stats.stretches == 0) stringResource(R.string.stats_route_none)
        else stringResource(R.string.stats_route_text, stats.heardStretches, stats.stretches),
    )
    Text(stringResource(R.string.stats_private), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Figure(@StringRes title: Int, value: String, text: String) = Column(Modifier.padding(bottom = 8.dp)) {
    Section(title)
    Text(value, style = MaterialTheme.typography.headlineMedium)
    Text(text, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun InsightDialog(@StringRes title: Int, onDismiss: () -> Unit, content: @Composable () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(title)) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
)
