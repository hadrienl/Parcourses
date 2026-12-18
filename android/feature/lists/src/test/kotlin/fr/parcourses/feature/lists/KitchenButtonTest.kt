package fr.parcourses.feature.lists

import android.app.Application
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.KitchenButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Indice TalkBack d'un `KitchenButton` : seulement s'il est actif (relecture de #278). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class KitchenButtonTest {
    @get:Rule
    val rule = createComposeRule()

    private fun hint(enabled: Boolean): String? {
        rule.setContent {
            KitchenButton(
                "Cuisiner",
                onClick = {},
                modifier = Modifier.testTag("button"),
                enabled = enabled,
                onClickLabel = "Ouvrir la recette",
            )
        }
        return rule
            .onNodeWithTag("button")
            .fetchSemanticsNode()
            .config
            .getOrElseNullable(SemanticsActions.OnClick) { null }
            ?.label
    }

    @Test
    fun anEnabledButtonSaysWhatItOpens() = assertEquals("Ouvrir la recette", hint(enabled = true))

    @Test
    fun aDisabledButtonOffersNoAction() = assertNull(hint(enabled = false))
}
