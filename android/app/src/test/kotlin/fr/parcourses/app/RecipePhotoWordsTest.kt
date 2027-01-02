package fr.parcourses.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class RecipePhotoWordsTest {
    /** Mots d'une ligne, posés bout à bout depuis [x] ; « ⟂ » laisse la place d'une colonne. */
    private fun row(
        text: String,
        y: Int,
        x: Int = 0,
        slope: Double = 0.0,
        confidence: Float = 95f,
    ): List<RecipePhotoWord> {
        var left = x
        return text.split(" ").mapIndexedNotNull { index, word ->
            val start = left
            left += if (word == "⟂") 40 else word.length * 10 + 5
            val top = y + (start * slope).roundToInt()
            RecipePhotoWord(word, start, top, left - 5, top + 20, index == 0, confidence).takeIf { word != "⟂" }
        }
    }

    @Test
    fun splitsTwoColumnsReadInOneLine() {
        val lines = RecipePhotoWords.lines(row("1 kg de tomates ⟂ 150 g de riz", 0))
        assertEquals(listOf("1 kg de tomates", "150 g de riz"), lines.map { it.text })
    }

    @Test
    fun straightensATiltedPage() {
        val words =
            row("Faites revenir les oignons dans une grande poêle", 0, slope = 0.1) +
                row("puis ajoutez le riz et couvrez aussitôt", 30, slope = 0.1) +
                row("et ⟂ laissez cuire à couvert vingt minutes", 60, slope = 0.1)
        val lines = RecipePhotoWords.lines(words)
        assertEquals(lines[2].y, lines[3].y, 2.0)
        assertEquals(20.0, lines[0].height, 4.0)
    }

    @Test
    fun aDoubtfulNumberRefusesTheRecipe() {
        fun page(confidence: Float) =
            RecipePhotoWords.lines(
                row("Riz pilaf", 0) +
                    row("Pour 4 personnes", 40) +
                    row("Ingrédients", 80) +
                    row("3 oignons", 120, confidence = confidence) +
                    row("Préparation", 160) +
                    row("1. Faites revenir les oignons.", 200, confidence = 50f),
            )
        assertTrue(page(80f)[3].doubtful)
        assertFalse(page(95f)[3].doubtful)
        assertNull(RecipePhotoResult.parse(page(80f)))
        // Le numéro d'une étape n'est pas une quantité : sa suite le vérifie.
        assertNotNull(RecipePhotoResult.parse(page(95f)))
    }
}
