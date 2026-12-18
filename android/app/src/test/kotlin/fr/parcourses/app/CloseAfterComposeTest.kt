package fr.parcourses.app

import android.app.Application
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** [closeAfterCompose] : la fermeture voit une app déjà démontée, jamais une app encore vivante. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class CloseAfterComposeTest {
    private val rule = createComposeRule()
    private var disposed = false

    @get:Rule
    val rules = closeAfterCompose(rule) { check(disposed) { "Base fermée alors que l'app est encore composée" } }

    @Test
    fun closingWaitsForTheAppToBeGone() {
        rule.setContent { DisposableEffect(Unit) { onDispose { disposed = true } } }
        rule.waitForIdle()
        assertFalse(disposed)
    }
}
