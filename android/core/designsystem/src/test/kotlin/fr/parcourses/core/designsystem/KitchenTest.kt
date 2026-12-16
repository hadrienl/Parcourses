package fr.parcourses.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Jetons `kitchen.color.marche` (#202, Android #226) : contrastes AA calculés, accord avec les listes Marché. */
class KitchenTest {
    private fun ratio(
        foreground: Color,
        background: Color,
    ): Double {
        val first = foreground.luminance().toDouble()
        val second = background.luminance().toDouble()
        return (maxOf(first, second) + 0.05) / (minOf(first, second) + 0.05)
    }

    private fun readable(
        name: String,
        foreground: Color,
        background: Color,
        minimum: Double,
    ) {
        val value = ratio(foreground, background)
        assertTrue("$name : ${"%.2f".format(value)}:1 < $minimum:1", value >= minimum)
    }

    @Test
    fun textChipsAndButtonsReachAaInEveryAppearance() {
        for (dark in listOf(false, true)) {
            for (high in listOf(false, true)) {
                val c = kitchenColors(dark, high)
                val text = if (high) 7.0 else AA_TEXT
                val where = "${if (dark) "sombre" else "clair"}${if (high) ", contraste augmenté" else ""}"
                for (background in listOf(c.canvas, c.card)) {
                    readable("$where, encre", c.ink, background, text)
                    readable("$where, encre atténuée", c.inkMuted, background, if (high) 7.0 else AA_TEXT)
                }
                // Accent : 5,2:1 sur `canvas` en clair (le contraste augmenté le fonce à 7,6:1).
                readable("$where, accent", c.accent, c.card, AA_TEXT)
                readable("$where, bouton principal", c.onAccent, c.accent, AA_TEXT)
                readable("$where, bouton tonal", c.onAccentContainer, c.accentContainer, AA_TEXT)
                readable("$where, prêt à cuisiner", c.onHerbContainer, c.herbContainer, AA_TEXT)
                readable("$where, safran", c.onSaffronContainer, c.saffronContainer, AA_TEXT)
                readable("$where, contour", c.outline, c.card, 3.0)
                readable("$where, herbe", c.herb, c.card, 3.0)
                if (high) readable("$where, filet", c.divider, c.card, 3.0)
            }
        }
    }

    @Test
    fun kitchenAndMarketListsShareTheirColors() {
        for (dark in listOf(false, true)) {
            for (high in listOf(false, true)) {
                val kitchen = kitchenColors(dark, high)
                val lists = marketListColors(dark, high)
                assertEquals(kitchen.canvas, lists.paper)
                assertEquals(kitchen.ink, lists.ink)
                assertEquals(kitchen.inkMuted, lists.inkMuted)
                assertEquals(kitchen.accent, lists.accent)
                assertEquals(kitchen.herb, lists.thread)
                assertEquals(kitchen.band, lists.paperEdge)
            }
        }
    }

    @Test
    fun dishPhotosKeepRecipeOrderWithoutDuplicatesAndAtMostThree() {
        val keys =
            mapOf(
                "Courgettes" to "zucchini",
                "Courgette" to "zucchini",
                "Œufs" to "egg",
                "Riz" to "rice",
                "Lait" to "milk",
            )
        val photos = DishPhotos.photos(listOf("Sel", "Courgettes", "Courgette", "Œufs", "Riz", "Lait"), keys::get)
        assertEquals(listOf("zucchini", "egg", "rice"), photos.map { it.key })
        assertEquals("Ingrédients principaux : courgettes, œufs, riz", DishPhotos.spoken(photos))
        assertNull(DishPhotos.spoken(emptyList()))
    }

    @Test
    fun dishPhotosUseTheEmbeddedCatalog() {
        assertEquals(listOf("apple"), DishPhotos.photos(listOf("Pommes", "Pommes")).map { it.key })
    }

    private companion object {
        const val AA_TEXT = 4.5
    }
}
