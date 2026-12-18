package fr.parcourses.app

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.milliseconds

/** Ouverture de la base (#226, écart 22). Robolectric pour `Log` seulement, sans [ParcoursesApp] ni sa base native. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class LocalStorageTest {
    private var opens = 0
    private var readable = false
    private val storage =
        LocalStorage(retryDelay = 400.milliseconds) {
            opens++
            check(readable) { "file is not a database" }
        }

    @Test
    fun aReadableDatabaseIsOpenedOnce() =
        runTest {
            readable = true
            assertEquals(StorageState.Opening, storage.state.value)

            storage.open()
            storage.open()
            storage.retry()

            assertTrue(storage.isReady)
            assertTrue(storage.awaitOpened())
            assertEquals(1, opens)
        }

    @Test
    fun aFailureIsToldThenANewAttemptOpensTheDatabaseAndReleasesTheLaunch() =
        runTest {
            val launch = async { storage.awaitReady() }
            storage.open()
            assertEquals(StorageState.Failed(), storage.state.value)
            assertFalse(storage.awaitOpened())

            storage.retry()
            assertEquals(StorageState.Failed(hasRetried = true), storage.state.value)
            assertTrue(launch.isActive)

            readable = true
            storage.retry()
            assertEquals(StorageState.Ready, storage.state.value)
            advanceUntilIdle()
            assertTrue(launch.isCompleted)
        }

    @Test
    fun aSecondTapDuringAnAttemptStartsNothing() =
        runTest {
            storage.open()
            launch { storage.retry() }
            runCurrent()
            assertEquals(StorageState.Failed(isRetrying = true), storage.state.value)

            storage.retry()
            advanceUntilIdle()

            assertEquals(2, opens)
        }

    @Test
    fun anInterruptedAttemptCanBeStartedAgain() =
        runTest {
            val blocked = CompletableDeferred<Unit>()
            var first = true
            val storage =
                LocalStorage(retryDelay = 400.milliseconds) {
                    if (first) {
                        first = false
                        error("file is not a database")
                    }
                    blocked.await()
                }
            storage.open()
            val attempt = launch { storage.retry() }
            advanceUntilIdle()

            attempt.cancel()
            advanceUntilIdle()
            assertEquals(StorageState.Failed(), storage.state.value)

            blocked.complete(Unit)
            storage.retry()
            assertTrue(storage.isReady)
        }
}
