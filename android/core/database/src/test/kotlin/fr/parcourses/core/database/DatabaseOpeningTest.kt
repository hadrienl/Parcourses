package fr.parcourses.core.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Base écrite par une version plus récente de l'app (#226, écart 22) : refusée, jamais effacée, et réessayable. */
@RunWith(AndroidJUnit4::class)
class DatabaseOpeningTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val file = context.getDatabasePath(NAME)

    private fun database() =
        ParcoursesDatabaseFactory.create(context, Dispatchers.IO, AndroidSQLiteDriver(), name = NAME)

    private fun <T> raw(block: (SQLiteDatabase) -> T): T =
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use(block)

    private fun names(): List<String> =
        raw { db ->
            db.rawQuery("SELECT name FROM lists", null).use { rows ->
                buildList { while (rows.moveToNext()) add(rows.getString(0)) }
            }
        }

    private fun writeListThenSetVersion(version: Int) {
        database().let { db ->
            runBlocking { db.open() }
            db.close()
        }
        raw { db ->
            db.execSQL(
                "INSERT INTO lists (id, name, createdAt, updatedAt, syncState, role) " +
                    "VALUES ('l', 'Courses', 0, 0, 'SYNCED', 'Owner')",
            )
            db.version = version
        }
    }

    @After
    fun deleteFile() {
        context.deleteDatabase(NAME)
    }

    @Test
    fun aNewerDatabaseIsRefusedAndKeptThenOpensAgainWithTheSameInstance() =
        runBlocking {
            writeListThenSetVersion(NEWER)
            val db = database()

            repeat(2) { assertTrue(runCatching { db.open() }.isFailure) }

            assertEquals(NEWER, raw { it.version })
            assertEquals(listOf("Courses"), names())

            // L'app sait de nouveau lire ce fichier : « Réessayer » suffit, sans relancer l'app.
            raw { it.version = ParcoursesDatabase.VERSION }
            db.open()
            db.close()
            assertEquals(listOf("Courses"), names())
        }

    private companion object {
        const val NAME = "opening-test.db"
        const val NEWER = 999
    }
}
