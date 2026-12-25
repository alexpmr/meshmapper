package com.pt2vhf.meshmapper

import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.pt2vhf.meshmapper.core.CoverageGrid
import com.pt2vhf.meshmapper.core.Sample
import com.pt2vhf.meshmapper.core.Signal
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [35])
class SampleStoreTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val heard = Sample(1_800_000_000_000, -15.79, -47.88, 8f, "LONG_FAST", Signal(-97, 5.25f, 22.75f, 2))

    @Test
    fun `readings and silences come back as they were stored`() {
        val silent = heard.copy(signal = null)
        val unknown = heard.copy(preset = null, signal = Signal(-97, 5.25f, 22.75f, null))
        for (sample in listOf(heard, silent, unknown)) app.store.add(sample, queue = true)
        assertEquals(listOf(heard, silent, unknown), app.store.queued(10).values.toList())
        assertEquals(Counts(total = 2, queued = 3), app.store.counts())
    }

    @Test
    fun `an update keeps the readings of version 1`() {
        val file = app.getDatabasePath("samples.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                """CREATE TABLE sample (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    time INTEGER NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL, acc REAL NOT NULL,
                    rssi INTEGER NOT NULL, snr REAL NOT NULL, margin REAL NOT NULL,
                    queued INTEGER NOT NULL)""",
            )
            db.execSQL("CREATE INDEX sample_queued ON sample(id) WHERE queued = 1")
            db.execSQL("INSERT INTO sample VALUES (7, 1800000000000, -15.79, -47.88, 8, -97, 5.25, 22.75, 1)")
            db.execSQL("INSERT INTO sample VALUES (9, 1800000000000, -15.70, -47.88, 8, -97, 5.25, 22.75, 0)")
            db.version = 1
        }
        val old = heard.copy(preset = null, signal = Signal(-97, 5.25f, 22.75f, null))
        assertEquals(mapOf(7L to old), app.store.queued(10))
        val grid = CoverageGrid()
        assertEquals(9L, app.store.addTo(grid, 0))
        assertEquals(2, grid.size)
        app.store.add(heard, queue = true)
        assertEquals(setOf(7L, 10L), app.store.queued(10).keys)
    }
}
