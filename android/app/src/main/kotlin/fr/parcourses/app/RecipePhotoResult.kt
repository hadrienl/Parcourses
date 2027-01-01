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
        private val partPattern = Regex("""(?i)\b([1-9][0-9]{0,2})\s*(?:personnes?|parts?|pers\.?)(?!\p{L})""")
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
        fun parse(text: String): RecipePhotoResult? {
            val lines =
                text
                    .lineSequence()
                    .map(String::trim)
                    .filter(String::isNotEmpty)
                    .toList()
            val headings =
                lines.map {
                    Normalizer
                        .normalize(
                            it.lowercase(),
                            Normalizer.Form.NFD,
                        ).replace(Regex("""\p{M}"""), "")
                        .trim(' ', ':')
                }
            val ingredientsStart = headings.indexOfFirst { it in setOf("ingredients", "les ingredients") }
            val stepsStart = headings.indexOfFirst { it in setOf("preparation", "etapes", "methode") }
            if (ingredientsStart <= 0 || stepsStart <= ingredientsStart + 1 ||
                stepsStart >= lines.lastIndex
            ) {
                return null
            }
            val name = lines.first().takeIf { it.length <= 200 } ?: return null
            val servings =
                partPattern
                    .find(lines.take(ingredientsStart).joinToString(" "))
                    ?.groupValues
                    ?.get(1)
                    ?.toIntOrNull() ?: return null
            val ingredients =
                lines.subList(ingredientsStart + 1, stepsStart).map { line ->
                    val match = ingredientPattern.matchEntire(line) ?: return null
                    val (quantity, unit, rawName) = match.destructured
                    val fraction = quantity.split("/")
                    val numerator = fraction.first().replace(',', '.').toDoubleOrNull() ?: 0.0
                    val denominator = if (fraction.size == 2) fraction[1].toDoubleOrNull() ?: 0.0 else 1.0
                    val raw = fractions[quantity] ?: (numerator / denominator)
                    val perPortion = raw / servings
                    if (!perPortion.isFinite() || perPortion <= 0 || perPortion > 1_000_000) return null
                    val rounded = (perPortion * 1000).roundToInt() / 1000.0
                    val ingredient = rawName.replace(namePrefix, "").trim()
                    val unsupportedUnit =
                        unsupportedUnits.containsMatchIn(ingredient) ||
                            ingredient.startsWith("c.", ignoreCase = true)
                    if (rounded <= 0 || ingredient.isEmpty() || ingredient.length > 200) return null
                    if (ingredient.first().isDigit() || (unit.isEmpty() && unsupportedUnit)) return null
                    Ingredient(ingredient, rounded, units[unit.lowercase()] ?: "C62")
                }
            val steps = mutableListOf<String>()
            for (line in lines.drop(stepsStart + 1)) {
                val numbered = stepPattern.matchEntire(line)
                if (numbered != null) {
                    steps += numbered.groupValues[1]
                } else if (steps.isEmpty()) {
                    steps += line
                } else {
                    steps[steps.lastIndex] += " " + line
                }
            }
            if (ingredients.size > 100 || steps.size > 100 || steps.any { it.length > 3000 }) return null
            return RecipePhotoResult(name, servings, ingredients, steps)
        }
    }
}
