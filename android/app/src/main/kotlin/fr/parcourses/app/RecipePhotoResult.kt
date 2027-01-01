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
            Regex("""(?i)[•·–-]?\s*(\d+/\d+|\d+(?:[,.]\d+)?|[¼½¾])\s*(?:(kg|g|ml|cl|l|pièces?)\s+|\s+)(.+)""")
        private val stepPattern = Regex("""[0-9]+[.)]\s+(.+)""")
        private val unsupportedUnits = Regex("""(?i)^(?:c\.|cuill\p{L}*|pincées?|verres?|tasses?|mg|dl|oz)\b""")
        private val namePrefix = Regex("""(?i)^(?:de\s+|d['’])""")
        private val units =
            mapOf(
                "kg" to "KGM",
                "g" to "GRM",
                "ml" to "MLT",
                "cl" to "CLT",
                "l" to "LTR",
                "pièce" to "C62",
                "pièces" to "C62",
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
                val value = perPortion(quantity, servings)
                val readable = isName(name) && (unit.isNotEmpty() || !hasUnsupportedUnit(name))
                if (value == null || !readable) {
                    null
                } else {
                    Ingredient(name, value, units[unit.lowercase()] ?: "C62")
                }
            }

        private fun isName(name: String) = name.length in 1..MAX_NAME && !name.first().isDigit()

        private fun hasUnsupportedUnit(name: String) =
            unsupportedUnits.containsMatchIn(name) || name.startsWith("c.", ignoreCase = true)

        /** Quantité d'une portion, au millième ; `null` hors du contrat. */
        private fun perPortion(
            quantity: String,
            servings: Int,
        ): Double? {
            val terms = quantity.split("/").map { it.replace(',', '.').toDoubleOrNull() ?: 0.0 }
            val raw = fractions[quantity] ?: (terms.first() / (terms.getOrNull(1) ?: 1.0))
            return (raw / servings)
                .takeIf { it.isFinite() && it <= MAX_VALUE }
                ?.let { (it * PRECISION).roundToInt() / PRECISION }
                ?.takeIf { it > 0 }
        }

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
                        headings.indexOfFirst(ingredientHeadings::contains),
                        headings.indexOfFirst(stepHeadings::contains),
                    )
                return page.takeIf {
                    it.ingredientsStart > 0 &&
                        it.stepsStart > it.ingredientsStart + 1 &&
                        it.stepsStart < lines.lastIndex
                }
            }

            private fun heading(line: String) =
                Normalizer.normalize(line.lowercase(), Normalizer.Form.NFD).replace(marks, "").trim(' ', ':')
        }
    }
}
