package com.iquintero.kavern.data.local.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What keeps a phone's database from being lost when the app updates. Room writes the schema of each version to `app/schemas`;
 * a new version needs its schema there, a migration from the one before, and a test here that moves data through that step.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KavernDatabaseMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), KavernDatabase::class.java)

    @Test
    fun `the migrations lead from the first version to the current one without a gap`() {
        val steps = KavernDatabase.migrations.sortedBy { it.startVersion }

        assertEquals(1, steps.first().startVersion)
        assertEquals(KavernDatabase.VERSION, steps.last().endVersion)
        steps.zipWithNext().forEach { (before, after) -> assertEquals(before.endVersion, after.startVersion) }
        assertTrue("every step goes up by one", steps.all { it.endVersion == it.startVersion + 1 })
    }

    @Test
    fun `the schema of the current version has been exported`() {
        val file = ApplicationProvider.getApplicationContext<android.content.Context>().assets.open("${KavernDatabase::class.java.name}/${KavernDatabase.VERSION}.json")
        val version = JSONObject(file.bufferedReader().use { it.readText() }).getJSONObject("database").getInt("version")

        assertEquals(KavernDatabase.VERSION, version)
    }

    @Test
    fun `a database made at the current version holds what was put in it and is what Room expects`() {
        helper.createDatabase(NAME, KavernDatabase.VERSION).use { db ->
            db.execSQL("INSERT INTO reading_sessions(bookId, seriesId, startMs, endMs, startPage, endPage, pages, uploaded, closed) VALUES (7, 3, 1000, 2000, 10, 20, 300, 0, 1)")
        }

        helper.runMigrationsAndValidate(NAME, KavernDatabase.VERSION, true, *KavernDatabase.migrations).use { db ->
            db.query("SELECT bookId, endPage, uploaded FROM reading_sessions").use { cursor ->
                assertEquals(1, cursor.count)
                cursor.moveToFirst()
                assertEquals(7, cursor.getInt(0))
                assertEquals(20, cursor.getInt(1))
                assertEquals(0, cursor.getInt(2))
            }
        }
    }

    private companion object {
        const val NAME = "migration-test"
    }
}
