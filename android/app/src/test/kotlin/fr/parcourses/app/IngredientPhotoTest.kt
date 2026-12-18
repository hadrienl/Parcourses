package fr.parcourses.app

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.designsystem.StandardPhotos
import fr.parcourses.core.designsystem.TAG_PRODUCT_AISLE
import fr.parcourses.core.designsystem.TAG_PRODUCT_PHOTO
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Écart 5 de #226 : ingrédients d'une recette ouverte depuis les courses, avec leur vignette comme sur iOS. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class IngredientPhotoTest {
    @get:Rule
    val rule = createComposeRule()

    /** Vignette du produit, sinon icône de son rayon ; aucune pour l'ingrédient consulté, marqué en gras. */
    @Test
    fun ingredientsShowTheirPhotoExceptTheConsultedOne() {
        rule.setContent {
            ParcoursesTheme {
                Column {
                    IngredientRow("Lait", "20 cl", "Lait, 20 centilitres", highlighted = false)
                    IngredientRow("Zorglub", "1", "Zorglub, 1", highlighted = false)
                }
            }
        }
        rule.onNodeWithTag("$TAG_PRODUCT_PHOTO.${StandardPhotos.key("Lait")}", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("$TAG_PRODUCT_AISLE.other", useUnmergedTree = true).assertExists()
    }

    /** Ingrédient consulté : pas de vignette, en grand texte non plus (vignette au-dessus du nom). */
    @Test
    fun theConsultedIngredientHasNoPhoto() {
        var scale by mutableFloatStateOf(1f)
        rule.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, scale)) {
                ParcoursesTheme { IngredientRow("Lait", "20 cl", "Lait, 20 centilitres", highlighted = true) }
            }
        }
        rule
            .onNodeWithTag(
                "$TAG_PRODUCT_PHOTO.${StandardPhotos.key("Lait")}",
                useUnmergedTree = true,
            ).assertDoesNotExist()
        scale = 2f
        rule
            .onNodeWithTag(
                "$TAG_PRODUCT_PHOTO.${StandardPhotos.key("Lait")}",
                useUnmergedTree = true,
            ).assertDoesNotExist()
    }
}
