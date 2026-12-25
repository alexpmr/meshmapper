package com.pt2vhf.meshmapper

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pt2vhf.meshmapper.core.PrivateArea
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private val RADII_M = listOf(200, 500, 1_000, 2_000)

/** The places where nothing is recorded, and a way to add the one in the middle of the map. */
@Composable
fun PrivateAreas(app: MapperApp, camera: MapCamera) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val areas by app.settings.privateAreas.collectAsStateWithLifecycle()
    val view by camera.view.collectAsStateWithLifecycle()
    var adding by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Section(R.string.private_areas)
    Text(stringResource(R.string.private_text), style = MaterialTheme.typography.bodySmall)
    areas.forEachIndexed { index, area ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.private_area, index + 1, area.radiusM), Modifier.weight(1f))
            TextButton(onClick = { app.settings.setPrivateAreas(areas - area) }) { Text(stringResource(R.string.remove)) }
        }
    }
    TextButton(onClick = { adding = true }, enabled = view != null) { Text(stringResource(R.string.private_add)) }

    val place = view?.first?.takeIf { adding } ?: return@Column
    var radius by rememberSaveable { mutableIntStateOf(RADII_M[1]) }
    AlertDialog(
        onDismissRequest = { adding = false },
        title = { Text(stringResource(R.string.private_add_title)) },
        text = {
            Column {
                Text(stringResource(R.string.private_add_text))
                for (option in RADII_M) {
                    Row(
                        Modifier.fillMaxWidth().selectable(option == radius, role = Role.RadioButton) { radius = option }.padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = option == radius, onClick = null)
                        Text(stringResource(R.string.private_radius, option))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                adding = false
                val area = PrivateArea((place.south + place.north) / 2, (place.west + place.east) / 2, radius)
                app.settings.setPrivateAreas(areas + area)
                scope.launch(Dispatchers.IO) { app.store.unqueueIn(area) }
            }) { Text(stringResource(R.string.private_create)) }
        },
        dismissButton = { TextButton(onClick = { adding = false }) { Text(stringResource(R.string.cancel)) } },
    )
}
