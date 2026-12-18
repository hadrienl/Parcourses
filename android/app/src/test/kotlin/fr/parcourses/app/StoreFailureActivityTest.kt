package fr.parcourses.app

import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.database.ParcoursesDatabase
import fr.parcourses.core.database.ParcoursesDatabaseFactory
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** [ParcoursesApp] sur un fichier écrit par une version plus récente de l'app, posé avant l'ouverture. */
class NewerStoreParcoursesApp : ParcoursesApp() {
    val file: File get() = getDatabasePath(NAME)

    fun <T> raw(block: (SQLiteDatabase) -> T): T = SQLiteDatabase.openOrCreateDatabase(file, null).use(block)

    override fun createContainer(): AppContainer {
        file.parentFile?.mkdirs()
        raw { db ->
            db.execSQL("CREATE TABLE IF NOT EXISTS future (note TEXT)")
            db.execSQL("INSERT INTO future VALUES ('Courses')")
            db.version = NEWER
        }
        return AppContainer(this, config = null) { context ->
            ParcoursesDatabaseFactory.create(context, Dispatchers.IO, AndroidSQLiteDriver(), name = NAME)
        }
    }

    companion object {
        const val NAME = "newer-test.db"
        const val NEWER = 999
    }
}

/** Écart 22 de #226 : base plus récente que l'app, du lancement à « Réessayer ». */
@RunWith(AndroidJUnit4::class)
@Config(application = NewerStoreParcoursesApp::class)
class StoreFailureActivityTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<NewerStoreParcoursesApp>()

    private fun intent() = Intent(Intent.ACTION_VIEW).setClass(app, MainActivity::class.java)

    private fun shown(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun await(tag: String) {
        rule.waitUntil(WAIT) { shown(tag) }
        rule.waitForIdle()
    }

    private fun retry() = rule.onNodeWithTag(TAG_STORE_RETRY).performScrollTo().performClick()

    /** Le fichier redevient lisible par cette version (remplacé ici par un fichier vide de même nom). */
    private fun makeReadable() =
        app.raw { db ->
            db.execSQL("DROP TABLE future")
            db.version = 0
        }

    @After
    fun tearDown() {
        app.container.database.close()
        app.deleteDatabase(NewerStoreParcoursesApp.NAME)
    }

    @Test
    fun aNewerDatabaseShowsTheFailureAndIsLeftAsItIs() {
        ActivityScenario.launch<MainActivity>(intent()).use { scenario ->
            await(TAG_STORE_FAILURE)
            rule.onNodeWithText("Aucune liste n’a été supprimée.").assertExists()

            retry()
            rule.waitUntil(WAIT) { app.container.storage.state.value == StorageState.Failed(hasRetried = true) }
            rule.waitForIdle()
            rule.onNodeWithText("Vos listes ne s’ouvrent toujours pas.").assertExists()
            scenario.recreate()
            rule.onNodeWithTag(TAG_STORE_FAILURE).assertIsDisplayed()

            assertEquals(NewerStoreParcoursesApp.NEWER, app.raw { it.version })
            val notes =
                app.raw { db ->
                    db.rawQuery("SELECT note FROM future", null).use {
                        it.moveToFirst()
                        it.getString(0)
                    }
                }
            assertEquals("Courses", notes)
        }
    }

    @Test
    fun aLinkReceivedOnTheFailureOpensOnceTheDatabaseDoes() {
        app.container.accountKind.write(AccountKind.Email)
        val link = intent().setData(Uri.parse("parcourses://invitation#AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCde"))
        ActivityScenario.launch<MainActivity>(link).use {
            await(TAG_STORE_FAILURE)
            makeReadable()
            retry()

            await("invitation-close")
            assertTrue(app.container.storage.isReady)
            assertEquals(ParcoursesDatabase.VERSION, app.raw { it.version })
        }
    }

    @Test
    fun aRotationOnTheFailureKeepsTheVisitToResume() {
        ActivityScenario.launch<MainActivity>(intent()).use { scenario ->
            await(TAG_STORE_FAILURE)
            scenario.recreate()
            makeReadable()
            retry()

            await("lists-account")
            // La reprise au lancement a bien eu lieu : plus personne ne peut la demander.
            assertFalse(app.container.launchResume.claim(coldStart = true))
        }
    }

    private companion object {
        const val WAIT = 10_000L
    }
}
