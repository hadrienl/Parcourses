package fr.parcourses.app

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.text.Normalizer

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
        /** Une recette aux parts, quantités et étapes lisibles ; sinon rien : un doute refuse la page. */
        fun parse(lines: List<RecipePhotoLine>): RecipePhotoResult? {
            val page = RecipePhotoPage.of(lines)
            val list = page?.let { RecipePhotoIngredients.read(it.ingredients, it.unit, it.servings) }
            val steps = page?.let { RecipePhotoSteps.read(it.steps, it.unit) }
            if (list == null || steps == null) return null
            // Le contrat exige une quantité par ingrédient : ceux qui n'en ont pas sont dits, sans en inventer.
            val also =
                list.unmeasured
                    .joinToString(", ")
                    .ifEmpty { null }
                    ?.let { "Prévoir aussi : $it." }
            return RecipePhotoResult(page.name, page.servings, list.measured, listOfNotNull(also) + steps)
                .takeIf { it.fitsContract() }
        }

        private fun RecipePhotoResult.fitsContract() =
            ingredients.isNotEmpty() &&
                maxOf(ingredients.size, steps.size) <= MAX_LINES &&
                steps.all { it.length <= MAX_STEP }

        private const val MAX_LINES = 100
        private const val MAX_STEP = 3000
    }
}

/** Texte lu et sa place sur la page, en pixels ; [y] est le milieu de la ligne. */
internal data class RecipePhotoLine(
    val text: String,
    val x: Double,
    val y: Double,
    val width: Double,
    val height: Double,
    /** Nombre mal assuré : une quantité ou des parts ainsi lues refusent la recette. */
    val doubtful: Boolean = false,
) {
    val right get() = x + width

    /** Sans casse ni accents, à longueur égale : une position trouvée ici vaut aussi dans [text]. */
    val folded get() = text.folded()
}

private val marks = Regex("""\p{M}""")

internal fun String.folded() =
    Normalizer.normalize(lowercase(), Normalizer.Form.NFD).replace(marks, "").replace('’', '\'')

internal fun List<Double>.median() = if (isEmpty()) 0.0 else sorted()[size / 2]

/** Suite d'une ligne coupée : « prolongez- » + « la » reste un seul mot. */
internal fun joined(
    start: String,
    end: String,
) = if (start.endsWith("-") || start.endsWith("/")) start + end else "$start $end"
