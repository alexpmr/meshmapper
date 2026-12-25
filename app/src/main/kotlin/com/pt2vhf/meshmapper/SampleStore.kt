package com.pt2vhf.meshmapper

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.pt2vhf.meshmapper.core.CSV_HEADER
import com.pt2vhf.meshmapper.core.Cell
import com.pt2vhf.meshmapper.core.CoverageGrid
import com.pt2vhf.meshmapper.core.Heard
import com.pt2vhf.meshmapper.core.PrivateArea
import com.pt2vhf.meshmapper.core.Sample
import com.pt2vhf.meshmapper.core.Signal
import com.pt2vhf.meshmapper.core.Stats
import com.pt2vhf.meshmapper.core.csvLine
import com.pt2vhf.meshmapper.core.stretchOf
import com.pt2vhf.meshmapper.core.testPlaceOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Every reading, and which ones still have to reach the site. Calls block; keep them off the main thread. */
class SampleStore(context: Context) : SQLiteOpenHelper(context, "samples.db", null, 4) {
    private val _version = MutableStateFlow(0)

    /** Changes whenever the stored readings or the queue do. */
    val version: StateFlow<Int> = _version.asStateFlow()

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE sample (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                time INTEGER NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL, acc REAL NOT NULL,
                rssi INTEGER, snr REAL, margin REAL, hops INTEGER, preset TEXT,
                queued INTEGER NOT NULL, heard_back INTEGER NOT NULL DEFAULT 0)""",
        )
        db.execSQL("CREATE INDEX sample_queued ON sample(id) WHERE queued = 1")
        createPassed(db)
    }

    /** The squares passed with the radio listening. They never leave the phone. */
    private fun createPassed(db: SQLiteDatabase) =
        db.execSQL("CREATE TABLE passed (row INTEGER NOT NULL, col INTEGER NOT NULL, PRIMARY KEY (row, col)) WITHOUT ROWID")

    /** Version 3 did not have who heard this radio, nor version 2 the squares passed. Version 1 had neither places where nothing was heard, nor hops, nor preset. */
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion >= 2) {
            db.execSQL("ALTER TABLE sample ADD COLUMN heard_back INTEGER NOT NULL DEFAULT 0")
            if (oldVersion == 2) createPassed(db)
            return
        }
        db.execSQL("DROP INDEX sample_queued")
        db.execSQL("ALTER TABLE sample RENAME TO sample_1")
        onCreate(db)
        val columns = "id, time, lat, lon, acc, rssi, snr, margin, queued"
        db.execSQL("INSERT INTO sample ($columns) SELECT $columns FROM sample_1")
        db.execSQL("DROP TABLE sample_1")
    }

    /** [queue] marks the reading for upload; one recorded while sharing is off is never sent later. */
    fun add(sample: Sample, queue: Boolean) {
        val row = ContentValues().apply {
            put("time", sample.timeMillis)
            put("lat", sample.lat)
            put("lon", sample.lon)
            put("acc", sample.accuracyM)
            put("rssi", sample.signal?.rssi)
            put("snr", sample.signal?.snr)
            put("margin", sample.signal?.marginDb)
            put("hops", sample.signal?.hops)
            put("preset", sample.preset)
            put("queued", if (queue) 1 else 0)
            put("heard_back", if (sample.signal?.heardBack == true) 1 else 0)
        }
        writableDatabase.insertOrThrow("sample", null, row)
        writePassed(stretchOf(sample.lat, sample.lon))
        changed()
    }

    fun addPassed(stretch: Cell) {
        writePassed(stretch)
        changed()
    }

    private fun writePassed(stretch: Cell) =
        writableDatabase.execSQL("INSERT OR IGNORE INTO passed VALUES (?, ?)", arrayOf(stretch.row, stretch.col))

    /** The oldest [limit] readings still to send, by id. */
    fun queued(limit: Int): Map<Long, Sample> = readableDatabase.rawQuery(
        "SELECT $COLUMNS FROM sample WHERE queued = 1 ORDER BY id LIMIT $limit",
        null,
    ).use { c -> buildMap { while (c.moveToNext()) put(c.getLong(0), c.sample()) } }

    /** The latest [limit] receptions by id, the newest first. */
    fun latest(limit: Int): Map<Long, Sample> = readableDatabase.rawQuery(
        "SELECT $COLUMNS FROM sample WHERE rssi IS NOT NULL ORDER BY id DESC LIMIT $limit",
        null,
    ).use { c -> buildMap { while (c.moveToNext()) put(c.getLong(0), c.sample()) } }

    /** Writes every reading as a table, the oldest first. */
    fun writeCsv(out: Appendable) {
        out.append(CSV_HEADER)
        readableDatabase.rawQuery("SELECT $COLUMNS FROM sample ORDER BY id", null).use { c ->
            while (c.moveToNext()) out.append(csvLine(c.sample()))
        }
    }

    /** The reading in the current row, read by [COLUMNS]. */
    private fun Cursor.sample() = Sample(
        getLong(1), getDouble(2), getDouble(3), getFloat(4), getString(9),
        if (isNull(5)) null else Signal(getInt(5), getFloat(6), getFloat(7), if (isNull(8)) null else getInt(8), getInt(10) == 1),
    )

    /** Takes queued readings up to [lastId] out of the queue; with the default, all of them. */
    fun unqueue(lastId: Long = Long.MAX_VALUE) {
        writableDatabase.execSQL("UPDATE sample SET queued = 0 WHERE queued = 1 AND id <= ?", arrayOf(lastId))
        changed()
    }

    /** Takes the queued readings inside [area] out of the queue. */
    fun unqueueIn(area: PrivateArea) {
        for ((id, sample) in queued(Int.MAX_VALUE)) {
            if (area.has(sample.lat, sample.lon)) writableDatabase.execSQL("UPDATE sample SET queued = 0 WHERE id = ?", arrayOf(id))
        }
        changed()
    }

    /** The places where a test signal of this radio was heard by someone. */
    fun heardBackPlaces(): Set<Cell> = readableDatabase.rawQuery("SELECT lat, lon FROM sample WHERE heard_back = 1", null).use { c ->
        buildSet { while (c.moveToNext()) add(testPlaceOf(c.getDouble(0), c.getDouble(1))) }
    }

    fun counts(): Counts = readableDatabase.rawQuery(
        "SELECT (SELECT COUNT(rssi) FROM sample), (SELECT COUNT(*) FROM sample WHERE queued = 1)",
        null,
    ).use { c ->
        c.moveToFirst()
        Counts(c.getInt(0), c.getInt(1))
    }

    /** Adds the readings after [afterId] to [grid] and returns the last id seen. */
    fun addTo(grid: CoverageGrid, afterId: Long): Long = readableDatabase.rawQuery(
        "SELECT id, lat, lon, margin, heard_back FROM sample WHERE id > ? ORDER BY id",
        arrayOf(afterId.toString()),
    ).use { c ->
        var last = afterId
        while (c.moveToNext()) {
            last = c.getLong(0)
            grid.add(c.getDouble(1), c.getDouble(2), if (c.isNull(3)) null else c.getFloat(3), c.getInt(4) == 1)
        }
        last
    }

    /** What was heard from [timeMillis] on, oldest first. */
    fun heardSince(timeMillis: Long): List<Heard> = readableDatabase.rawQuery(
        "SELECT time, rssi, snr, margin, hops FROM sample WHERE time >= ? AND rssi IS NOT NULL ORDER BY time",
        arrayOf(timeMillis.toString()),
    ).use { c ->
        buildList {
            while (c.moveToNext()) {
                val hops = if (c.isNull(4)) null else c.getInt(4)
                add(Heard(c.getLong(0), Signal(c.getInt(1), c.getFloat(2), c.getFloat(3), hops)))
            }
        }
    }

    fun stats(): Stats {
        val grid = CoverageGrid()
        val heard = HashSet<Cell>()
        var receptions = 0
        var direct = 0
        var repeated = 0
        readableDatabase.rawQuery("SELECT lat, lon, margin, hops FROM sample WHERE rssi IS NOT NULL", null).use { c ->
            while (c.moveToNext()) {
                receptions++
                if (!c.isNull(3)) if (c.getInt(3) == 0) direct++ else repeated++
                grid.add(c.getDouble(0), c.getDouble(1), c.getFloat(2))
                heard += stretchOf(c.getDouble(0), c.getDouble(1))
            }
        }
        val passed = readableDatabase.rawQuery("SELECT row, col FROM passed", null).use { c ->
            buildList { while (c.moveToNext()) add(Cell(c.getLong(0), c.getLong(1))) }
        }
        return Stats(grid.coveredM2, receptions, direct, repeated, passed.size, passed.count { it in heard })
    }

    private fun changed() = synchronized(_version) { _version.value++ }

    private companion object {
        const val COLUMNS = "id, time, lat, lon, acc, rssi, snr, margin, hops, preset, heard_back"
    }
}

/** [total] counts packets heard; [queued] also has the places where nothing was. */
data class Counts(val total: Int = 0, val queued: Int = 0)
