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

    /** Thème de base et douze mois (#285), dans les quatre apparences. */
    private fun everyAppearance(check: (where: String, palette: KitchenPalette, dark: Boolean, high: Boolean) -> Unit) {
        for (palette in KitchenPalette.entries) {
            for (dark in listOf(false, true)) {
                for (high in listOf(false, true)) {
                    val mode = "${if (dark) "sombre" else "clair"}${if (high) ", contraste augmenté" else ""}"
                    check("$palette, $mode", palette, dark, high)
                }
            }
        }
    }

    @Test
    fun textChipsAndButtonsReachAaInEveryAppearance() =
        everyAppearance { where, palette, dark, high ->
            val c = kitchenColors(dark, high, palette)
            val text = if (high) 7.0 else AA_TEXT
            for (background in listOf(c.canvas, c.card, c.band)) {
                readable("$where, encre", c.ink, background, text)
                readable("$where, encre atténuée", c.inkMuted, background, text)
                readable("$where, accent", c.accent, background, AA_TEXT)
            }
            if (!dark) readable("$where, légende de la photo", c.inkMuted, c.photoBackdrop, text)
            readable("$where, bouton principal", c.onAccent, c.accent, AA_TEXT)
            readable("$where, bouton tonal", c.onAccentContainer, c.accentContainer, AA_TEXT)
            readable("$where, prêt à cuisiner", c.onHerbContainer, c.herbContainer, AA_TEXT)
            readable("$where, safran", c.onSaffronContainer, c.saffronContainer, AA_TEXT)
            for (background in listOf(c.canvas, c.card)) {
                readable("$where, contour", c.outline, background, 3.0)
                readable("$where, herbe", c.herb, background, 3.0)
            }
            if (high) readable("$where, filet", c.divider, c.card, 3.0)
        }

    @Test
    fun kitchenAndMarketListsShareTheirColors() =
        everyAppearance { where, palette, dark, high ->
            val kitchen = kitchenColors(dark, high, palette)
            val lists = marketListColors(dark, high, palette)
            assertEquals(where, kitchen.canvas, lists.paper)
            assertEquals(where, kitchen.ink, lists.ink)
            assertEquals(where, kitchen.inkMuted, lists.inkMuted)
            assertEquals(where, kitchen.accent, lists.accent)
            assertEquals(where, kitchen.herb, lists.thread)
            assertEquals(where, kitchen.band, lists.paperEdge)
            assertEquals(where, kitchenColors(!dark, palette = palette).accent, lists.inverseAccent)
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
