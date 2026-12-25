package com.pt2vhf.meshmapper

import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.pt2vhf.meshmapper.core.CSV_HEADER
import com.pt2vhf.meshmapper.core.CoverageGrid
import com.pt2vhf.meshmapper.core.PrivateArea
import com.pt2vhf.meshmapper.core.Sample
import com.pt2vhf.meshmapper.core.Signal
import com.pt2vhf.meshmapper.core.csvLine
import com.pt2vhf.meshmapper.core.stretchOf
import com.pt2vhf.meshmapper.core.testPlaceOf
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

    @Test
    fun `an update from version 2 keeps the readings and starts counting the route`() {
        val file = app.getDatabasePath("samples.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                """CREATE TABLE sample (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    time INTEGER NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL, acc REAL NOT NULL,
                    rssi INTEGER, snr REAL, margin REAL, hops INTEGER, preset TEXT,
                    queued INTEGER NOT NULL)""",
            )
            db.execSQL("CREATE INDEX sample_queued ON sample(id) WHERE queued = 1")
            db.execSQL("INSERT INTO sample VALUES (7, 1800000000000, -15.79, -47.88, 8, -97, 5.25, 22.75, 2, 'LONG_FAST', 1)")
            db.version = 2
        }
        assertEquals(mapOf(7L to heard), app.store.queued(10))
        assertEquals(0, app.store.stats().stretches)
        app.store.addPassed(stretchOf(heard.lat, heard.lon))
        assertEquals(1, app.store.stats().heardStretches)
        app.store.add(heard.copy(signal = heard.signal!!.copy(heardBack = true)), queue = false)
        assertEquals(setOf(testPlaceOf(heard.lat, heard.lon)), app.store.heardBackPlaces())
    }

    @Test
    fun `an update from version 3 keeps the readings and the route`() {
        val file = app.getDatabasePath("samples.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                """CREATE TABLE sample (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    time INTEGER NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL, acc REAL NOT NULL,
                    rssi INTEGER, snr REAL, margin REAL, hops INTEGER, preset TEXT,
                    queued INTEGER NOT NULL)""",
            )
            db.execSQL("CREATE INDEX sample_queued ON sample(id) WHERE queued = 1")
            db.execSQL("CREATE TABLE passed (row INTEGER NOT NULL, col INTEGER NOT NULL, PRIMARY KEY (row, col)) WITHOUT ROWID")
            db.execSQL("INSERT INTO sample VALUES (7, 1800000000000, -15.79, -47.88, 8, -97, 5.25, 22.75, 2, 'LONG_FAST', 1)")
            db.execSQL("INSERT INTO passed VALUES (1, 2)")
            db.version = 3
        }
        assertEquals(mapOf(7L to heard), app.store.queued(10))
        assertEquals(1, app.store.stats().stretches)
    }

    @Test
    fun `a new private area takes its readings out of the queue only`() {
        val away = heard.copy(lat = -15.90)
        for (sample in listOf(heard, away)) app.store.add(sample, queue = true)
        app.store.unqueueIn(PrivateArea(heard.lat, heard.lon, 500))
        assertEquals(listOf(away), app.store.queued(10).values.toList())
        assertEquals(2, app.store.latest(10).size)
    }

    @Test
    fun `the numbers tell where the route had a signal`() {
        val near = heard.copy(lat = heard.lat + 0.0001, signal = heard.signal!!.copy(hops = 0))
        val quiet = heard.copy(lat = -15.90, signal = null)
        for (sample in listOf(heard, near, quiet)) app.store.add(sample, queue = false)
        repeat(2) { app.store.addPassed(stretchOf(-15.95, -47.88)) }
        val stats = app.store.stats()
        assertEquals(listOf(2, 1, 1, 3, 1), stats.run { listOf(receptions, direct, repeated, stretches, heardStretches) })
        assertEquals(listOf(heard.signal, near.signal), app.store.heardSince(heard.timeMillis).map { it.signal })
        assertEquals(0, app.store.heardSince(heard.timeMillis + 1).size)
    }

    @Test
    fun `the history has the latest receptions first, and the table has everything`() {
        val silent = heard.copy(timeMillis = heard.timeMillis + 1, signal = null)
        val later = heard.copy(timeMillis = heard.timeMillis + 2)
        for (sample in listOf(heard, silent, later)) app.store.add(sample, queue = false)
        assertEquals(listOf(later, heard), app.store.latest(10).values.toList())
        assertEquals(listOf(later), app.store.latest(1).values.toList())
        assertEquals(CSV_HEADER + listOf(heard, silent, later).joinToString("", transform = ::csvLine), buildString { app.store.writeCsv(this) })
    }
}
