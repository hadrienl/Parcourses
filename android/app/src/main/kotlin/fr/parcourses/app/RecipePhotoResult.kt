package fr.parcourses.app

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.text.Normalizer
import kotlin.math.roundToInt

internal data class RecipePhotoResult(
    val name: String,
    val servings: Int,
    val ingredients: List<Ingredient>,
    val steps: List<String>,
) {
    data class Ingredient(
        val name: String,
        val value: Double,
        val unit: String,
    )

    val payload get() =
        buildJsonObject {
            put("servings", servings)
            put(
                "recipe",
                buildJsonObject {
                    put("@context", "https://schema.org")
                    put("@type", "Recipe")
                    put("name", name)
                    put(
                        "recipeYield",
                        buildJsonObject {
                            put("@type", "QuantitativeValue")
                            put("value", 1)
                            put("unitText", "portion")
                        },
                    )
                    put(
                        "recipeIngredient",
                        buildJsonArray {
                            ingredients.forEach { ingredient ->
                                add(
                                    buildJsonObject {
                                        put("@type", "PropertyValue")
                                        put("name", ingredient.name)
                                        put("value", ingredient.value)
                                        put("unitCode", ingredient.unit)
                                    },
                                )
                            }
                        },
                    )
                    put(
                        "recipeInstructions",
                        buildJsonArray {
                            steps.forEach { step ->
                                add(
                                    buildJsonObject {
                                        put("@type", "HowToStep")
                                        put("text", step)
                                    },
                                )
                            }
                        },
                    )
                },
            )
        }

    companion object {
        private val partPattern =
            Regex("""(?i)^(?:pour\s+)?([1-9][0-9]{0,2})\s*(?:personnes?|parts?|pers\.?)(?!\p{L})""")
        private val ingredientPattern =
            Regex(
                """(?i)[•·–-]?\s*(\d+/\d+|\d+(?:[,.]\d+)?|[¼½¾])\s*""" +
                    """(?:(kgs?|kilos?|kilogrammes?|g|grs?|grammes?|ml|millilitres?|cl|centilitres?|l|litres?|""" +
                    """pi[èÈ]ces?)\.?\s+|\s+)(.+)""",
            )
        private val stepPattern = Regex("""[0-9]+[.)]\s+(.+)""")
        private val namePrefix = Regex("""(?i)^(?:de\s+|d['’])""")

        // « 3 à 4 », « 2 x 400 g », « 1.500 » : plage ou quantité composée, jamais réduite à son premier nombre.
        private val range = Regex("""^(?:à|a|ou|et|x|soit)(?!\p{L})""")
        private val thousands = Regex("""[1-9]\d*\.\d{3}""")

        // Sans unité reconnue, ces débuts disent qu'elle a été perdue (« 200 de farine », « 2 cs d'huile »).
        private val lostUnit =
            Regex(
                """^(?:d['’]|(?:de|c|cs|cc|càs|càc|cas|cac|cà|cuil\p{L}*|pincées?|verres?|tasses?|mg|dl|dcl|oz|""" +
                    """livres?|décilitres?|demi\p{L}*)(?!\p{L}))""",
            )
        private val units =
            mapOf(
                "kg" to "KGM",
                "kilo" to "KGM",
                "kilogramme" to "KGM",
                "g" to "GRM",
                "gr" to "GRM",
                "gramme" to "GRM",
                "ml" to "MLT",
                "millilitre" to "MLT",
                "cl" to "CLT",
                "centilitre" to "CLT",
                "l" to "LTR",
                "litre" to "LTR",
                "pièce" to "C62",
            )
        private val fractions = mapOf("¼" to 0.25, "½" to 0.5, "¾" to 0.75)

        // Une page, des sections explicites et des quantités lisibles. Un résultat incomplet reste un échec.
        fun parse(text: String): RecipePhotoResult? =
            Page.of(text)?.let { page ->
                val steps = steps(page.steps)
                servings(page.intro)?.let { servings ->
                    // Une seule ligne illisible refuse toute la recette : rien n'est deviné.
                    val ingredients = page.ingredients.mapNotNull { ingredient(it, servings) }
                    RecipePhotoResult(page.name, servings, ingredients, steps)
                        .takeIf { ingredients.size == page.ingredients.size && it.fitsContract() }
                }
            }

        private fun RecipePhotoResult.fitsContract() =
            name.length <= MAX_NAME &&
                name.any(Char::isLetter) &&
                maxOf(ingredients.size, steps.size) <= MAX_LINES &&
                steps.all { it.length <= MAX_STEP }

        /** Parts annoncées par une seule ligne ; ni plage, ni fraction. */
        private fun servings(intro: List<String>): Int? =
            intro
                .mapNotNull { partPattern.find(it) }
                .singleOrNull()
                ?.let { it.groupValues[1].toInt() }

        private fun ingredient(
            line: String,
            servings: Int,
        ): Ingredient? =
            ingredientPattern.matchEntire(line)?.destructured?.let { (quantity, unit, rawName) ->
                val name = rawName.replace(namePrefix, "").trim()
                val amount = amount(quantity)
                val code = units[unit.ifEmpty { "pièce" }.lowercase().removeSuffix("s")]
                val readable = isName(name) && (unit.isNotEmpty() || isCountable(rawName, amount))
                val value = perPortion(amount, servings)
                if (code == null || value == null || !readable) null else Ingredient(name, value, code)
            }

        private fun isName(name: String) =
            name.length in 1..MAX_NAME && name.first().isLetter() && !range.containsMatchIn(name.lowercase())

        /** Une centaine de pièces trahit une unité mal lue (« 2009 farine » pour « 200 g »). */
        private fun isCountable(
            name: String,
            amount: Double,
        ) = amount <= MAX_COUNT && "cuill" !in name.lowercase() && !lostUnit.containsMatchIn(name.lowercase())

        /** Quantité écrite ; 0 quand elle est ambiguë, donc refusée. */
        private fun amount(quantity: String): Double {
            if (thousands.matches(quantity)) return 0.0
            val terms = quantity.split("/").map { it.replace(',', '.').toDoubleOrNull() ?: 0.0 }
            return fractions[quantity] ?: (terms.first() / (terms.getOrNull(1) ?: 1.0))
        }

        /** Quantité d'une portion, au millième ; `null` hors du contrat. */
        private fun perPortion(
            amount: Double,
            servings: Int,
        ): Double? =
            (amount / servings)
                .takeIf { it.isFinite() && it <= MAX_VALUE }
                ?.let { (it * PRECISION).roundToInt() / PRECISION }
                ?.takeIf { it > 0 }

        /** Une ligne sans numéro prolonge l'étape précédente. */
        private fun steps(lines: List<String>): List<String> {
            val steps = mutableListOf<String>()
            for (line in lines) {
                val numbered = stepPattern.matchEntire(line)
                when {
                    numbered != null -> steps += numbered.groupValues[1]
                    steps.isEmpty() -> steps += line
                    else -> steps[steps.lastIndex] += " " + line
                }
            }
            return steps
        }

        private const val MAX_NAME = 200
        private const val MAX_LINES = 100
        private const val MAX_STEP = 3000
        private const val MAX_COUNT = 100.0
        private const val MAX_VALUE = 1_000_000.0
        private const val PRECISION = 1000.0
    }

    /** Page découpée par ses titres de sections, toutes deux non vides. */
    private class Page(
        private val lines: List<String>,
        private val ingredientsStart: Int,
        private val stepsStart: Int,
    ) {
        val name get() = lines.first()
        val intro get() = lines.subList(1, ingredientsStart)
        val ingredients get() = lines.subList(ingredientsStart + 1, stepsStart)
        val steps get() = lines.drop(stepsStart + 1)

        companion object {
            private val marks = Regex("""\p{M}""")
            private val ingredientHeadings = setOf("ingredients", "les ingredients")
            private val stepHeadings = setOf("preparation", "etapes", "methode")

            fun of(text: String): Page? {
                val lines = text.lines().map(String::trim).filter(String::isNotEmpty)
                val headings = lines.map(::heading)
                val page =
                    Page(
                        lines,
                        headings.onlyIndex(ingredientHeadings),
                        headings.onlyIndex(stepHeadings),
                    )
                return page.takeIf {
                    it.ingredientsStart > 0 &&
                        it.stepsStart > it.ingredientsStart + 1 &&
                        it.stepsStart < lines.lastIndex
                }
            }

            /** Un titre répété annonce une seconde recette : rien ne dit où la première s'arrête. */
            private fun List<String>.onlyIndex(titles: Set<String>) =
                if (count(titles::contains) == 1) indexOfFirst(titles::contains) else -1

            private fun heading(line: String) =
                Normalizer.normalize(line.lowercase(), Normalizer.Form.NFD).replace(marks, "").trim(' ', ':')
        }
    }
}
