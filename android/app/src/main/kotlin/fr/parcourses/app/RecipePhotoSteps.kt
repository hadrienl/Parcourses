package fr.parcourses.app

/** Étapes numérotées, à puces ou en paragraphes ; `null` dès qu'une ligne semble manquer. */
internal object RecipePhotoSteps {
    private const val MIN_STEP = 25
    private const val TIGHT = 1.4
    private const val LOOSE = 1.3
    private const val PARAGRAPH = 1.9
    private const val INDENT = 3
    private const val MAX_SKIPPED = 5
    private const val MAX_FOOTER = 40
    private val letter = Regex("""\p{L}""")
    private const val AWAY = 2.6

    // Le point est facultatif si une majuscule suit.
    private val numberedSentence = Regex("""(\d{1,2})(?:\s?[.)]\s*|\s+[-–]?\s*)(\p{Lu}.+)""")
    private val numberedText = Regex("""(\d{1,2})[.)]\s+(.+)""")
    private val bullet = Regex("""^[•·–▪◦+-]\s""")
    private val leadingNumber = Regex("""^(\d{1,2})(?:[.)\s]|$)""")
    private val leadingBullet = Regex("""^[•·–▪◦+-]\s*""")

    private fun RecipePhotoLine.number(): Pair<Int, String>? =
        (numberedSentence.matchEntire(text) ?: numberedText.matchEntire(text))?.destructured?.let { (number, step) ->
            number.toInt() to step
        }

    /** Première étape de chaque suite 1, 2, 3… de phrases. « 1 Oignon, 2 Carottes » est trop court pour en être une. */
    fun starts(lines: List<RecipePhotoLine>): List<RecipePhotoLine> {
        fun isStep(
            line: RecipePhotoLine,
            value: Int,
        ) = line.number()?.let { it.first == value && it.second.length >= MIN_STEP } == true
        return if (lines.any { isStep(it, 2) }) lines.filter { isStep(it, 1) } else emptyList()
    }

    fun isNumbered(line: RecipePhotoLine) = line.number() != null

    /** Un numéro suivant, ou une puce comme celles des étapes, se trouve parmi d'autres lignes. */
    fun resume(
        steps: List<RecipePhotoLine>,
        rest: List<RecipePhotoLine>,
    ): Boolean {
        val last = steps.mapNotNull { it.number()?.first }.maxOrNull() ?: 0
        val bulleted = steps.any { bullet.containsMatchIn(it.text) }
        return rest.any { line ->
            leadingNumber.find(line.text)?.let { it.groupValues[1].toInt() in last + 1..last + MAX_SKIPPED }
                ?: (bulleted && leadingBullet.containsMatchIn(line.text))
        }
    }

    /** Lignes numérotées 1 puis 2. */
    fun follow(
        line: RecipePhotoLine,
        next: RecipePhotoLine,
    ) = line.number()?.first == 1 && next.number()?.first == 2

    private fun isSentence(text: String) = text.last() in ".!?…)»"

    /** Début d'étape : son numéro ou, sans numéros, une puce ou une phrase qui commence après une fin de paragraphe. */
    private fun opens(
        line: RecipePhotoLine,
        above: RecipePhotoLine,
        numbered: Boolean,
    ): Boolean {
        val apart =
            above.right < line.right - line.height * INDENT ||
                line.y - above.y > maxOf(line.height, above.height) * PARAGRAPH
        return when {
            numbered -> line.number() != null
            bullet.containsMatchIn(line.text) -> true
            else -> above.text.last() in ".!?" && line.text.first().isUpperCase() && apart
        }
    }

    fun read(
        source: List<RecipePhotoLine>,
        unit: Double,
    ): List<String>? {
        val columns = RecipePhotoIngredients.columns(source, unit)
        val reader = Reader(columns, source.any { it.number() != null }, unit)
        val steps = reader.steps.takeIf { columns.indices.all(reader::read) }
        return steps?.takeIf { it.isNotEmpty() && isFinished(it) }
    }

    /** Une étape en suspens, ou une dernière sans point quand les autres en ont un : sa fin n'a pas été lue. */
    private fun isFinished(steps: List<String>) =
        (isSentence(steps.last()) || steps.dropLast(1).none(::isSentence)) &&
            steps.all(letter::containsMatchIn) &&
            steps.none { RecipePhotoIngredients.isOpen(it.folded()) }

    private class Reader(
        private val columns: List<List<RecipePhotoLine>>,
        private val numbered: Boolean,
        private val unit: Double,
    ) {
        val steps = mutableListOf<String>()
        private var finished = false
        private val inside: Double
        private val between: Double

        init {
            val pairs = columns.flatMap { it.zipWithNext() }
            val (starts, others) = pairs.partition { (above, line) -> opens(line, above, numbered) }
            val gaps = others.map { (above, line) -> line.y - above.y }
            // Peu de lignes : la médiane peut être le trou lui-même, le plus petit écart le révèle.
            inside = minOf(gaps.median(), (gaps.minOrNull() ?: 0.0) * TIGHT)
            val usual = starts.map { (above, line) -> line.y - above.y }.median()
            // Interligne presque égal dans les étapes et entre elles : le plus sûr vaut pour les deux.
            between = if (inside > 0 && usual < inside * LOOSE) inside else usual
        }

        fun read(index: Int): Boolean {
            val column = columns[index]
            // Une colonne sans le numéro attendu n'est pas la suite ; sans numéros, rien ne dit l'ordre des colonnes.
            val follows = index == 0 || column.any { it.number()?.first == steps.size + 1 }
            if (!follows || (!numbered && columns.size > 1)) return false
            return column.indices.all { position ->
                val above = column.getOrNull(position - 1)
                finished || (isReadable(column[position], above) && add(column[position], above, index))
            }
        }

        /** Deux textes sur une rangée, ou « . Ajoutez » et « ? Ajoutez » : numéro non lu. */
        private fun isReadable(
            line: RecipePhotoLine,
            above: RecipePhotoLine?,
        ) = line.text.first() !in ".,;:)?" &&
            (above == null || line.y - above.y > unit * RecipePhotoIngredients.ROW)

        private fun add(
            line: RecipePhotoLine,
            above: RecipePhotoLine?,
            index: Int,
        ): Boolean {
            val last = steps.lastOrNull()
            return when {
                line.number() != null || (!numbered && (above == null || opens(line, above, false))) -> {
                    start(line, above)
                }

                last == null -> {
                    false
                }

                above != null && line.y - above.y > inside * RecipePhotoIngredients.MISSING -> {
                    finished = isAfterRecipe(line, above, last, index)
                    finished
                }

                else -> {
                    steps[steps.lastIndex] = joined(last, line.text)
                    true
                }
            }
        }

        private fun start(
            line: RecipePhotoLine,
            above: RecipePhotoLine?,
        ): Boolean {
            val number = line.number()
            steps += number?.second ?: line.text.replace(leadingBullet, "")
            // Un numéro sauté ou un blanc : une étape n'a pas été lue.
            return (number == null || number.first == steps.size) &&
                (above == null || line.y - above.y <= between * RecipePhotoIngredients.MISSING)
        }

        /** Une ligne sautée refuse ; un texte nettement plus bas, après la dernière phrase, n'est plus la recette. */
        private fun isAfterRecipe(
            line: RecipePhotoLine,
            above: RecipePhotoLine,
            last: String,
            index: Int,
        ) = line.y - above.y > inside * AWAY &&
            index == columns.lastIndex &&
            isSentence(last) &&
            // Un pied de page est court et sans point ; une phrase serait une consigne perdue.
            columns[index].none {
                it.y >= line.y && (isSentence(it.text) || it.text.length >= MAX_FOOTER || opens(it, line, numbered))
            }
    }
}
