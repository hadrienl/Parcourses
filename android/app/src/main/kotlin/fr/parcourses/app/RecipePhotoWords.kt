package fr.parcourses.app

import kotlin.math.cos
import kotlin.math.sin

/** Mot lu et son cadre, en pixels ; [opensLine] : premier de sa ligne. */
internal data class RecipePhotoWord(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val opensLine: Boolean,
    /** Assurance de la lecture, de 0 à 100. */
    val confidence: Float,
) {
    val height get() = bottom - top
    val x get() = (left + right) / 2.0
    val y get() = (top + bottom) / 2.0
}

/** Lignes de la page d'après ses mots : redressées, et coupées entre deux colonnes lues d'un trait. */
internal object RecipePhotoWords {
    private const val COLUMN_GAP = 1.2
    private const val MIN_WORDS = 4

    // Un 3 lu 8 est resté à 80 sur le corpus ; les nombres justes dépassent presque tous 87.
    private const val SURE = 85
    private val number = Regex("""[\d¼½¾]""")

    fun lines(words: List<RecipePhotoWord>): List<RecipePhotoLine> {
        val rows =
            words
                .rows { _, word -> word.opensLine }
                .map { row -> row.filter { it.text.isNotBlank() } }
                .filter { it.isNotEmpty() }
        val tilt =
            rows
                .filter { it.size >= MIN_WORDS }
                .map { (it.last().y - it.first().y) / (it.last().x - it.first().x) }
                .filter(Double::isFinite)
                .median()
                .let(Math::atan)
        return rows.flatMap { row ->
            val height = row.map { it.height.toDouble() }.median()
            row
                .rows { above, word -> word.left - above.right > height * COLUMN_GAP }
                .map { line(it, tilt) }
        }
    }

    private fun List<RecipePhotoWord>.rows(
        opens: (RecipePhotoWord, RecipePhotoWord) -> Boolean,
    ): List<List<RecipePhotoWord>> {
        val rows = mutableListOf<MutableList<RecipePhotoWord>>()
        for (word in this) {
            val above = rows.lastOrNull()?.last()
            if (above == null || opens(above, word)) rows += mutableListOf(word) else rows.last() += word
        }
        return rows
    }

    private fun line(
        words: List<RecipePhotoWord>,
        tilt: Double,
    ): RecipePhotoLine {
        // Milieux redressés, puis étendue de la ligne autour d'eux.
        val middles = words.map { it.y * cos(tilt) - it.x * sin(tilt) }
        val top = words.indices.minOf { middles[it] - words[it].height / 2.0 }
        val bottom = words.indices.maxOf { middles[it] + words[it].height / 2.0 }
        return RecipePhotoLine(
            text = words.joinToString(" ") { it.text.trim() },
            x = words.first().left * cos(tilt) + words.first().y * sin(tilt),
            y = (top + bottom) / 2,
            width = (words.last().right - words.first().left) / cos(tilt),
            height = bottom - top,
            doubtful = words.any { it.confidence < SURE && number.containsMatchIn(it.text) },
        )
    }
}
