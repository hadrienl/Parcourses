package fr.parcourses.app

import java.text.Normalizer
import kotlin.math.abs

/** Page découpée en titre, parts, ingrédients et étapes, d'après les titres, les numéros et la place des lignes. */
internal class RecipePhotoPage private constructor(
    val name: String,
    val servings: Int,
    val ingredients: List<RecipePhotoLine>,
    val steps: List<RecipePhotoLine>,
    /** Hauteur de ligne courante : toutes les distances s'y rapportent. */
    val unit: Double,
) {
    /** Repères de la page : titre de la liste, début des étapes et annonce des parts. */
    private class Marks(
        val list: RecipePhotoLine?,
        val start: RecipePhotoLine,
        val titled: Boolean,
        val yield: RecipePhotoLine,
        /** Même annonce répétée. */
        val repeated: List<RecipePhotoLine>,
    )

    /** Ingrédients et étapes : l'un sous l'autre, ou côte à côte. */
    private class Zones(
        private val lines: List<RecipePhotoLine>,
        private val marks: Marks,
        private val unit: Double,
    ) {
        private val spansPage =
            lines.any {
                it.y > marks.start.y + unit * ROW &&
                    it.x < marks.start.x - unit * 2 &&
                    it.right > marks.start.x + unit
            }
        private val listOnRight = marks.list?.takeIf { it.x > marks.start.x + unit * ASIDE }
        private val zone = lines.filter { isStep(it) && !(marks.titled && it == marks.start) && it != marks.yield }

        // Une durée au-dessus de la première étape n'en fait pas partie ; plus bas, elle appartient au texte.
        private val stepsTop = zone.filter { !it.isMeta() }.minOfOrNull { it.y } ?: 0.0
        private val under =
            zone.filter { it.y >= stepsTop - unit / 2 && !(it.y < stepsTop + unit / 2 && it.isMeta()) }
        private val box = under.filter { it.isEnd() }.minByOrNull { it.y }
        private val listStart = (marks.list ?: marks.yield).y

        val steps = under.filter { it.y <= (box?.y ?: Double.POSITIVE_INFINITY) - unit / 2 }
        val ingredients = lines.filter { isListed(it) && !isMark(it) && !isStep(it) && !it.isMeta() }

        /** Des étapes continuent sous l'encadré ou à côté, ou une seconde recette commence. */
        val goesOn: Boolean
            get() {
                val rest = under - steps.toSet()
                val beside =
                    rest.any { line ->
                        box != null &&
                            abs(line.x - box.x) > unit * ASIDE &&
                            steps.any { abs(it.x - line.x) < unit * 2 }
                    }
                return beside ||
                    (box != null && RecipePhotoSteps.resume(steps, rest)) ||
                    steps.any {
                        announcement.matches(it.folded) ||
                            (it.folded.startsWith("pour ") && yieldPattern.containsMatchIn(it.folded))
                    } ||
                    listsAgain
            }

        /** Lignes courtes, sans point, qui commencent par une quantité : la liste d'une autre recette. */
        private fun List<RecipePhotoLine>.quantities(): List<RecipePhotoLine> {
            val widest = maxOfOrNull { it.width } ?: 0.0
            return filter {
                it.width < widest * ROW && quantityStart.containsMatchIn(it.text) && it.text.last() !in ".!?"
            }.filterNot(RecipePhotoSteps::isNumbered)
        }

        /** Deux quantités de suite : la liste d'une autre recette. */
        private val listsAgain: Boolean
            get() =
                steps.quantities().isNotEmpty() ||
                    steps.filter { !RecipePhotoSteps.isNumbered(it) }.sortedBy { it.y }.zipWithNext().any {
                        it.toList().all { line -> RecipePhotoIngredients.ingredient(line.text, 1) != null }
                    }

        /** Une quantité hors de la liste et des étapes : la page n'est pas comprise. */
        val hasStrayQuantity =
            lines.any {
                it !in ingredients &&
                    it !in under &&
                    it != marks.yield &&
                    !it.isMeta() &&
                    RecipePhotoIngredients.ingredient(it.text, 1) != null
            }

        fun heads(): List<RecipePhotoLine> {
            val top = ingredients.minOf { it.y }
            return lines.filter {
                it.y < top &&
                    (it.y < marks.yield.y || it.height > unit * LARGE) &&
                    it != marks.yield &&
                    it != marks.list &&
                    it != marks.start &&
                    !it.isMeta() &&
                    it !in steps
            }
        }

        private fun isMark(line: RecipePhotoLine) =
            line == marks.list || line == marks.yield || (marks.titled && line == marks.start)

        private fun isListed(line: RecipePhotoLine) = line.y > listStart - unit / 2

        private fun isStep(line: RecipePhotoLine) =
            line.y > marks.start.y - unit / 2 &&
                when {
                    listOnRight != null -> line.x < listOnRight.x - unit * 2
                    else -> spansPage || line.x >= marks.start.x - unit * 2
                }
    }

    @Suppress("TooManyFunctions")
    companion object {
        private const val ROW = 0.6
        private const val ASIDE = 5
        private const val LARGE = 1.3
        private const val MAX_NAME = 200
        private const val MAX_YIELD = 20
        private const val MIN_SENTENCE = 40

        private val written = Regex("""[\p{L}\p{N}]""")
        private val ligatures = mapOf("ﬁ" to "fi", "ﬂ" to "fl", "ﬀ" to "ff")
        private val quantityStart = Regex("""^(?:[•·–▪◦+-]\s*)?[\d¼½¾]""")
        private val noise = Regex("""\s*[*®™|]+""")
        private val spaces = Regex("""\s+""")
        private val listTitle =
            Regex(
                """(?:les )?ingredients(?:\s*[:(]?\s*(?:pour .+|\d.*(?:personnes?|parts?|portions?|pers\.?)""" +
                    """\)?))?\s*:?""",
            )
        private val stepsTitle =
            Regex(
                """(?:(?:la |les )?(?:preparation|etapes|methode|realisation|recette|progression|instructio""" +
                    """ns)|preparation de la recette|etapes de (?:la )?preparation)(?:\s*\([^)]*\))?\s*:?""",
            )
        private val duration = Regex("""^\d+\s*(?:h|min)""")
        private val lone = Regex("""(?:\d+(?:[.,/]\d+)?|[¼½¾])\s*(?:[.)]|kg|g|gr|ml|cl|l)?""")
        private val yieldPattern =
            Regex(
                """^(?:(?:les )?ingredients\s*:?\s*)?(?:recette )?\(?(?:pour )?(?::\s*)?([1-9]\d?)(?:\s*(?:""" +
                    """[/–-]|a|ou)\s*([1-9]\d?))?\s*""" +
                    """(?:personnes?|pers\.?|convives|(?:parts?|portions?)(?! (?!environ)\p{L}))(?![a-z])""",
            )

        // Ligne qui ne dit que des parts : « 6 personnes », « Pour 8 crêpes ».
        private val announcement =
            Regex(
                """(?:recette )?\(?(?:pour )?(?::\s*)?\d{1,2}(?:\s*(?:[/–-]|a|ou)\s*\d{1,2})?\s*(?:pe""" +
                    """rsonnes?|parts?|portions?|pers\.?|convives)(?: environ)?\s*[:)]*|(?:recette )?pour """ +
                    """\d{1,2}(?: (?!min|h|sec|jour)\p{L}+)?\s*:?""",
            )
        private val meta =
            Regex(
                """(?:(?:temps de )?(?:preparation|prep\.?|cuisson|repos|marinade|refrigeration|congelation""" +
                    """|trempage|attente)\s*:?\s*(?:\d+(?:\s*(?:a|-|–|/)\s*\d+)?\s*(?:h|heures?|min|minutes?|mn""" +
                    """)\.?\s*\d*\s*)+[,;.–-]?\s*)+|(?:programme|difficulte|cout|budget|niveau|calories|materie""" +
                    """l|ustensiles?)\s*(?::.*)?|(?:temps de )?(?:cuisson|repos|marinade)\s*:?|(?:\d+(?:\s*(?:a""" +
                    """|-|–|/)\s*\d+)?\s*(?:h|heures?|min|minutes?|mn)\.?\s*\d*\s*)+""",
            )
        private val endTitle =
            Regex(
                """^(?:(?:nos?|notre|votre|l[ae]|les|l'|mon|mes) ?)?(?:petits? )?(?:astuces?|conseils?|trucs?|""" +
                    """variantes?|suggestions?|bon a savoir|a savoir|remarques?|notes?|accords?|vins?)""" +
                    """(?: (?:du chef|de pro|vin|mets))?\s*(?::|$)""",
            )

        fun of(source: List<RecipePhotoLine>): RecipePhotoPage? {
            val cleaned = source.map { it.cleaned() }.filter { written.containsMatchIn(it.text) }
            val unit = cleaned.map { it.height }.median()
            val lines = if (unit > 0) attached(cleaned, unit).withoutPageNumber() else emptyList()
            val marks = marks(lines, unit)
            val zones = marks?.let { Zones(lines - it.repeated.toSet(), it, unit) }?.takeIf { it.isUsable() }
            val name = zones?.let { name(it.heads(), unit) }
            val servings = marks?.yield?.servings()
            return if (zones == null || name == null || servings == null) {
                null
            } else {
                RecipePhotoPage(name, servings, zones.ingredients, zones.steps, unit)
            }
        }

        private fun Zones.isUsable() = ingredients.isNotEmpty() && steps.isNotEmpty() && !hasStrayQuantity && !goesOn

        /** Un titre de section répété annonce une seconde recette : rien ne dit où la première s'arrête. */
        private fun marks(
            lines: List<RecipePhotoLine>,
            unit: Double,
        ): Marks? {
            val lists = lines.filter { listTitle.matches(it.folded) }
            val titles = lines.filter { stepsTitle.matches(it.folded) && !it.hasDuration(lines, unit) }
            val numbers = RecipePhotoSteps.starts(lines)
            val list = lists.firstOrNull()
            val start =
                (titles.firstOrNull() ?: numbers.firstOrNull() ?: firstSentence(lines))
                    .takeIf { maxOf(lists.size, titles.size, numbers.size) <= 1 }
            val yields = start?.let { announced(lines, it, list, unit) }.orEmpty()
            val yield = yields.find { it == list } ?: yields.firstOrNull()
            val agreed = yield != null && yields.all { it == yield || it.repeats(yield, list, unit) }
            return if (start == null || yield == null || !agreed) {
                null
            } else {
                Marks(list, start, titles.isNotEmpty(), yield, yields - yield)
            }
        }

        /** Parts annoncées, hors du texte des étapes. */
        private fun announced(
            lines: List<RecipePhotoLine>,
            first: RecipePhotoLine,
            list: RecipePhotoLine?,
            unit: Double,
        ): List<RecipePhotoLine> {
            val listOnRight = list?.takeIf { it.x > first.x }
            return lines.filter { line ->
                val beside = line.x < first.x - unit * 2 || (listOnRight != null && line.x >= listOnRight.x - unit * 2)
                line.servings() != null && (beside || line.y < first.y + unit * ROW)
            }
        }

        /** « Pour 4 personnes » puis « Ingrédients pour 4 personnes », dans la même colonne : une seule annonce. */
        private fun RecipePhotoLine.repeats(
            yield: RecipePhotoLine,
            list: RecipePhotoLine?,
            unit: Double,
        ) = yield == list &&
            announcement.matches(folded) &&
            abs(x - yield.x) < unit * ASIDE &&
            y < yield.y + unit / 2 &&
            servings() == yield.servings()

        /** « Préparation : » suivi de « 15 min » est une durée. */
        private fun RecipePhotoLine.hasDuration(
            lines: List<RecipePhotoLine>,
            unit: Double,
        ) = lines.any { abs(it.y - y) < unit * ROW && it.x > x && duration.containsMatchIn(it.folded) }

        /** Sans titre ni numéro, les étapes commencent à la première phrase sous la dernière quantité. */
        private fun firstSentence(lines: List<RecipePhotoLine>): RecipePhotoLine? {
            val quantities = lines.filter { RecipePhotoIngredients.ingredient(it.text, 1) != null }
            // « 1 Pelez les tomates » sous des quantités : des étapes courtes, pas des ingrédients.
            val steps =
                lines.sortedBy { it.y }.zipWithNext().any { (line, next) ->
                    RecipePhotoSteps.follow(line, next) && quantities.any { it.y < line.y }
                }
            if (quantities.size < 2 || steps) return null
            val last = quantities.maxOf { it.y }
            return lines
                .filter {
                    it.y > last && it.text.length >= MIN_SENTENCE && it.text.first().isUpperCase() && !it.isMeta()
                }.minByOrNull { it.y }
        }

        /** Appels de note, marques et filets : jamais utiles à la recette. */
        private fun RecipePhotoLine.cleaned() =
            copy(
                text =
                    Normalizer
                        .normalize(text, Normalizer.Form.NFC)
                        .replace(noise, "")
                        .replace(spaces, " ")
                        .trim()
                        .let { ligatures.entries.fold(it) { text, (from, to) -> text.replace(from, to) } },
            )

        /** Numéro de page : un nombre seul, tout en bas. */
        private fun List<RecipePhotoLine>.withoutPageNumber(): List<RecipePhotoLine> {
            val last = maxByOrNull { it.y }
            return if (last == null || !last.text.all(Char::isDigit)) this else (this - last).withoutPageNumber()
        }

        /** Un numéro ou une quantité lus à part rejoignent le texte à leur droite. */
        private fun attached(
            source: List<RecipePhotoLine>,
            unit: Double,
        ): List<RecipePhotoLine> {
            val lines = source.toMutableList()
            for (head in source.filter { lone.matches(it.folded) && it in lines }) {
                val next =
                    lines
                        .filter {
                            abs(it.y - head.y) < unit / 2 &&
                                it.x >= head.right - unit / 2 &&
                                it.x - head.right < unit * 3
                        }.minByOrNull { it.x }
                        ?.takeIf { it.text.first().isLetter() }
                if (next != null) {
                    lines[lines.indexOf(next)] =
                        next.copy(
                            text = "${head.text} ${next.text}",
                            x = head.x,
                            width = next.right - head.x,
                            doubtful = head.doubtful || next.doubtful,
                        )
                    lines.remove(head)
                }
            }
            return lines
        }

        /** Parts annoncées ; une fourchette vaut son plus petit nombre, comme pour les agents. */
        private fun RecipePhotoLine.servings(): Int? =
            yieldPattern.find(folded)?.takeIf { !doubtful }?.destructured?.let { (least, most) ->
                // Au-delà de 20, une barre perdue (« 46 personnes » pour « 4/6 ») est plus probable qu'un banquet.
                least.toInt().takeIf { it <= MAX_YIELD && (most.isEmpty() || most.toInt() > it) }
            }

        private fun RecipePhotoLine.isMeta() = meta.matches(folded)

        /** Encadré qui suit les étapes. */
        private fun RecipePhotoLine.isEnd() = endTitle.containsMatchIn(folded)

        /** Titre : le plus grand texte au-dessus de la recette, sur deux lignes au besoin. */
        private fun name(
            heads: List<RecipePhotoLine>,
            unit: Double,
        ): String? {
            val written = heads.filter { it.text.any(Char::isLetter) }
            val tallest = written.maxOfOrNull { it.height } ?: return null
            val titles = written.filter { it.height > tallest * 3 / 4 }.sortedBy { it.y }
            var last = titles.first()
            var name = last.text
            if (tallest > unit * LARGE) {
                for (next in titles.drop(1)) {
                    if (next.y - last.y < tallest * 2 && abs(next.x - last.x) < tallest * 2) {
                        name += " " + next.text
                        last = next
                    }
                }
            }
            return name.takeIf { it.length <= MAX_NAME }
        }
    }
}
