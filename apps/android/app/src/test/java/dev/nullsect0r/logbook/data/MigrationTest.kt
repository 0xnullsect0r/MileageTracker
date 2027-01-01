package dev.nullsect0r.logbook.data

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals

/**
 * The version chain stays intact: a database built from the exported v1 schema, with an entry
 * in it, opens as the current version (Room validates every table) and gains places.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class MigrationTest {
    private val ctx = ApplicationProvider.getApplicationContext<Application>()

    @Test fun v1OpensAsCurrentWithPlaces() = runBlocking {
        val schema = JSONObject(File("schemas/dev.nullsect0r.logbook.data.LogbookDb/1.json").readText()).getJSONObject("database")
        val path = ctx.getDatabasePath("migrate.db").apply { parentFile?.mkdirs(); delete() }
        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val t = entities.getJSONObject(i)
                val name = t.getString("tableName")
                db.execSQL(t.getString("createSql").replace("\${TABLE_NAME}", name))
                t.optJSONArray("indices")?.let { ix -> for (j in 0 until ix.length()) db.execSQL(ix.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", name)) }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.execSQL("INSERT INTO entries (clientId, vehicleId, occurredOn, isPartialFill, odometerReset, readingEstimated, dirty, editedOnWeb, handEdited) VALUES ('e1', 'v1', '2026-12-31', 0, 0, 0, 1, 0, 0)")
            db.version = 1
        }
        val room = Room.databaseBuilder(ctx, LogbookDb::class.java, "migrate.db").allowMainThreadQueries().build()
        try {
            assertEquals("v1", room.entries().entry("e1")!!.vehicleId)
            room.places().upsert(Place("p", "Home", 1.0, 2.0))
            assertEquals(listOf("Home"), room.places().liveList().map { it.name })
        } finally { room.close() }
    }
}
