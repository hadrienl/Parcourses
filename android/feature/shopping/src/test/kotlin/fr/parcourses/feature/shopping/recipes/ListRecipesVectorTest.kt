package fr.parcourses.feature.shopping.recipes

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Vecteurs partagés de shared/test-vectors/list-recipes/ (#181), rejoués tels quels : mêmes résultats qu'iOS. */
class ListRecipesVectorTest {
    private val dir =
        File(
            requireNotNull(
                System.getProperty("parcourses.listRecipesVectors"),
            ) { "parcourses.listRecipesVectors absent" },
        )

    private fun vectors() =
        dir
            .listFiles()
            .orEmpty()
            .filter { it.extension == "json" }
            .sortedBy { it.name }
            .map { Json.parseToJsonElement(it.readText()).jsonObject }

    @Test
    fun everyVectorFunctionIsKnown() {
        val functions = vectors().map { it.getValue("function").jsonPrimitive.content }.toSet()
        assertEquals(setOf("recipeMenu", "rowMenu", "recipeSheet"), functions)
    }

    @Test
    fun everyCaseMatchesTheReference() {
        var count = 0
        val failures =
            vectors().flatMap { vector ->
                val function = vector.getValue("function").jsonPrimitive.content
                vector.getValue("cases").jsonArray.map { it.jsonObject }.mapNotNull { case ->
                    count++
                    val input = case.getValue("input").jsonObject
                    val actual = run(function, input)
                    val expected = case.getValue("expected")
                    if (actual == expected) null else "${vector["id"]} « ${case["name"]} » : $actual ≠ $expected"
                }
            }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
        assertTrue("aucun cas lu", count > 0)
    }

    private fun run(
        function: String,
        input: JsonObject,
    ): JsonElement {
        val listRecipes =
            input["listRecipes"]?.takeIf { it !is JsonNull }?.let {
                ListRecipesJson.decodeFromJsonElement(ListRecipes.serializer(), it)
            }
        val itemId = input.getValue("itemId").jsonPrimitive.content
        return when (function) {
            "recipeMenu" -> {
                recipeMenu(listRecipes, itemId, input.getValue("listFromBatch").jsonPrimitive.boolean).toJson()
            }

            "rowMenu" -> {
                val status =
                    when (val s = input.getValue("status").jsonPrimitive.content) {
                        "to_buy" -> RowStatus.ToBuy
                        "checked" -> RowStatus.Checked
                        "not_found" -> RowStatus.NotFound
                        else -> error("état inconnu : $s")
                    }
                rowMenu(status, listRecipes, itemId, input.getValue("listFromBatch").jsonPrimitive.boolean).toJson()
            }

            "recipeSheet" -> {
                recipeSheet(listRecipes, itemId, input.getValue("entryId").jsonPrimitive.content)?.let { sheet ->
                    buildJsonObject {
                        put("entry", sheet.entry.toJson())
                        put("others", JsonArray(sheet.others.map { it.toJson() }))
                    }
                } ?: JsonNull
            }

            else -> {
                error("fonction inconnue : $function")
            }
        }
    }

    private fun RecipeMenu.toJson() =
        buildJsonObject {
            put(
                "kind",
                when (kind) {
                    RecipeMenuKind.None -> "none"
                    RecipeMenuKind.Unavailable -> "unavailable"
                    RecipeMenuKind.Recipes -> "recipes"
                    RecipeMenuKind.Grouped -> "grouped"
                },
            )
            put("count", count)
            put("entries", JsonArray(entries.map { it.toJson() }))
        }

    private fun RecipeMenuEntry.toJson() =
        buildJsonObject {
            put("entryId", entryId)
            put("name", name)
            put("quantity", quantity)
            put("date", date)
            // Nombre entier écrit comme dans le JSON de référence (« 4 », pas « 4.0 »).
            put(
                "servings",
                servings?.let { if (it % 1.0 == 0.0) JsonPrimitive(it.toLong()) else JsonPrimitive(it) } ?: JsonNull,
            )
            put("ingredientIndexes", JsonArray(ingredientIndexes.map(::JsonPrimitive)))
        }

    private fun RowMenu.toJson() =
        buildJsonObject {
            put("hasMenu", hasMenu)
            put("items", JsonArray(items.map { it.toJson() }))
            put("accessibilityActions", JsonArray(accessibilityActions.map { it.toJson() }))
        }

    private fun RowMenuItem.toJson() =
        buildJsonObject {
            when (val item = this@toJson) {
                RowMenuItem.NotFound -> {
                    put("kind", "not_found")
                }

                RowMenuItem.Quantity -> {
                    put("kind", "quantity")
                }

                RowMenuItem.Unavailable -> {
                    put("kind", "unavailable")
                }

                is RowMenuItem.Recipe -> {
                    put("kind", "recipe")
                    put("entryId", item.entryId)
                }

                is RowMenuItem.Recipes -> {
                    put("kind", "recipes")
                    put("count", item.count)
                    put("entryId", item.entryId)
                }
            }
        }
}
