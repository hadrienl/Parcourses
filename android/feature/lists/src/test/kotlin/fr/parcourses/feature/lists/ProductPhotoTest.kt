package fr.parcourses.feature.lists

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.Bead
import fr.parcourses.core.designsystem.ItemPhoto
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.designsystem.ProductPhoto
import fr.parcourses.core.designsystem.StandardPhotos
import fr.parcourses.core.designsystem.TAG_PRODUCT_AISLE
import fr.parcourses.core.designsystem.TAG_PRODUCT_PHOTO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Vignettes des produits (#226, écart 5) : photo standard, sinon icône du rayon, comme `ProductPhoto` d'iOS. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ProductPhotoTest {
    @get:Rule
    val rule = createComposeRule()

    private fun show(
        fontScale: Float = 1f,
        content: @Composable () -> Unit,
    ) = rule.setContent {
        val density = LocalDensity.current.density
        CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
            ParcoursesTheme { KitchenTheme { Column { content() } } }
        }
    }

    private val milk = StandardPhotos.key("lait")

    @Test
    fun aKnownProductShowsItsPhotoAndAnUnknownOneItsAisleIcon() {
        assertNotNull("le lait a une photo standard", milk)
        show {
            ProductPhoto(milk, "dairy", Color.Gray)
            ProductPhoto(StandardPhotos.key("zorglub"), "bakery", Color.Gray)
        }
        rule
            .onNodeWithTag("$TAG_PRODUCT_PHOTO.$milk")
            .assertWidthIsEqualTo(32.dp)
            .assertHeightIsEqualTo(32.dp)
        // Sans photo : l'icône du rayon, à 70 % de la vignette ; pas d'icône pour un produit qui a sa photo.
        rule.onNodeWithTag("$TAG_PRODUCT_AISLE.bakery").assertWidthIsEqualTo(22.4.dp)
        rule.onNodeWithTag("$TAG_PRODUCT_AISLE.dairy").assertDoesNotExist()
    }

    /** Décorative : le nom du produit est lu à côté, la vignette ne dit rien. */
    @Test
    fun thePhotoIsDecorative() {
        show { ProductPhoto(milk, "dairy", Color.Gray) }
        val node = rule.onNodeWithTag("$TAG_PRODUCT_PHOTO.$milk").fetchSemanticsNode()
        assertFalse(SemanticsProperties.ContentDescription in node.config)
        assertFalse(SemanticsProperties.Text in node.config)
    }

    /** La vignette suit le texte, jusqu'à 44 dp. */
    @Test
    fun thePhotoGrowsWithTheTextUpTo44Dp() {
        show(fontScale = 1.3f) { ProductPhoto(milk, "dairy", Color.Gray) }
        rule.onNodeWithTag("$TAG_PRODUCT_PHOTO.$milk").assertWidthIsEqualTo(41.6.dp)
    }

    @Test
    fun thePhotoStopsAt44Dp() {
        show(fontScale = 2f) { ProductPhoto(milk, "dairy", Color.Gray) }
        rule.onNodeWithTag("$TAG_PRODUCT_PHOTO.$milk").assertWidthIsEqualTo(44.dp)
    }

    /** Comme iOS hors tailles d'accessibilité : à 150 %, la ligne d'article garde sa vignette. */
    @Test
    fun anItemRowKeepsItsPhotoAt150Percent() {
        show(fontScale = 1.5f) { ItemPhoto("lait", "dairy", checked = false) }
        rule.onNodeWithTag("$TAG_PRODUCT_PHOTO.$milk").assertExists()
    }

    /** Tailles d'accessibilité (dès AX1 sur iOS, 180 % ici) : la vignette disparaît, le libellé garde sa largeur. */
    @Test
    fun anItemRowDropsItsPhotoAtAccessibilitySizes() {
        show(fontScale = 1.8f) { ItemPhoto("lait", "dairy", checked = false) }
        rule.onNodeWithTag("$TAG_PRODUCT_PHOTO.$milk").assertDoesNotExist()
    }

    /** Ingrédient d'une recette : rayon déduit du nom, pour l'icône de repli. */
    @Test
    fun anIngredientAisleComesFromItsName() {
        assertEquals("dairy", StandardPhotos.aisle("crème fraîche"))
        assertEquals("other", StandardPhotos.aisle("zorglub"))
    }

    /** Liste : chaque article montre sa vignette, entre la case et le libellé. */
    @Test
    fun listRowsShowTheirPhoto() {
        val milkRow = ItemRow("1", "lait", "2", "dairy", "lait", isChecked = false)
        val other = ItemRow("2", "zorglub", null, "bakery", "zorglub", isChecked = true)
        show {
            ListDetailScreen(
                state =
                    ListDetailUiState(
                        name = "Semaine",
                        sections = listOf(ItemSection("dairy", "Crèmerie", listOf(milkRow, other))),
                    ),
                input = TextFieldState(),
                onSubmit = {},
                onSuggestion = {},
                onToggle = {},
                onDelete = {},
                onBack = {},
                onDismissError = {},
            )
        }
        // Fusionnée dans l'élément de la ligne, qui ne lit que le libellé : arbre non fusionné.
        rule.onNodeWithTag("$TAG_PRODUCT_PHOTO.$milk", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("$TAG_PRODUCT_AISLE.bakery", useUnmergedTree = true).assertExists()
    }

    /** Liste d'un lecteur : la vignette suit la coche, comme en édition. */
    @Test
    fun aReadOnlyRowShowsItsPhoto() {
        show { ReadOnlyItemRow(ItemRow("1", "lait", null, "dairy", "lait", isChecked = true), Bead.Checked) {} }
        rule.onNodeWithTag("$TAG_PRODUCT_PHOTO.$milk", useUnmergedTree = true).assertExists()
    }

    /** Ingrédient à cocher : vignette à côté de la case. */
    @Test
    fun aCookingIngredientShowsItsPhoto() {
        show { CookingIngredientRow("Lait", "20 cl", "Lait, 20 centilitres", false, RecipeRowPlace.of(0, 1), {}) }
        rule.onNodeWithTag("$TAG_PRODUCT_PHOTO.${StandardPhotos.key("Lait")}", useUnmergedTree = true).assertExists()
    }
}
