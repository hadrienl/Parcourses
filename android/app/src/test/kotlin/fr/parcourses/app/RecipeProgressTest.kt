package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuFavorite
import fr.parcourses.core.model.MenuRecipe
import fr.parcourses.core.model.MenuSnapshot
import fr.parcourses.feature.lists.HomeSummary
import fr.parcourses.feature.lists.MenuWeek
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** Coches de recette (#184) : vecteurs partagés rejoués sur le vrai dépôt, puis persistance propre à Android. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RecipeProgressTest {
    private val prefs =
        RuntimeEnvironment.getApplication().getSharedPreferences("menus", Context.MODE_PRIVATE).also {
            it.edit().clear().commit()
        }
    private var account = "a"
    private val clock = Clock.fixed(Instant.parse("2026-12-09T19:12:00Z"), ZoneOffset.UTC)

    private fun store() = RecipeProgressStore(prefs, { account }, clock)

    private val dir =
        File(
            requireNotNull(System.getProperty("parcourses.recipeProgressVectors")) {
                "parcourses.recipeProgressVectors absent"
            },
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
        assertEquals(setOf("recipeProgress", "pruneProgress", "cookedLast", "nextDish"), functions)
    }

    @Test
    fun everyCaseMatchesTheReference() {
        val failures =
            vectors().flatMap { vector ->
                val function = vector.getValue("function").jsonPrimitive.content
                vector.getValue("cases").jsonArray.map { it.jsonObject }.mapNotNull { case ->
                    prefs.edit().clear().commit()
                    val input = case.getValue("input").jsonObject
                    val actual =
                        when (function) {
                            "recipeProgress" -> replay(input)
                            "pruneProgress" -> prune(input)
                            "cookedLast" -> cookedLast(input)
                            "nextDish" -> nextDish(input)
                            else -> error("fonction inconnue : $function")
                        }
                    val expected = case.getValue("expected")
                    if (actual == expected) null else "${vector["id"]} « ${case["name"]} » : $actual ≠ $expected"
                }
            }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    /** Carte « Aujourd'hui » de l'accueil (#392). */
    private fun cookedLast(input: JsonObject): JsonElement {
        val names = { key: String -> input.getValue(key).jsonArray.map { it.jsonPrimitive.content } }
        val dishes = names("dishes").map { MenuEntry(it, "cal", "2026-12-09", 0, 2.0, MenuRecipe(it)) }
        return JsonArray(HomeSummary.cookedLast(dishes, names("cooked").toSet()).map { JsonPrimitive(it.id) })
    }

    /** « Plat suivant » de la fin de recette (#408). */
    private fun nextDish(input: JsonObject): JsonElement {
        val text = { json: JsonObject, key: String -> json.getValue(key).jsonPrimitive.content }
        val dishes =
            input.getValue("dishes").jsonArray.map { it.jsonObject }.map {
                val id = text(it, "id")
                MenuEntry(id, text(it, "calendar"), text(it, "date"), text(it, "position").toInt(), 2.0, MenuRecipe(id))
            }
        val next =
            MenuWeek.next(
                after = dishes.single { it.id == text(input, "after") },
                MenuSnapshot(entries = dishes),
                LocalDate.parse(text(input, "today")),
                input
                    .getValue("cooked")
                    .jsonArray
                    .map { it.jsonPrimitive.content }
                    .toSet(),
            )
        return JsonPrimitive(next?.id)
    }

    private fun ints(list: List<Int>) = JsonArray(list.map(::JsonPrimitive))

    // Rejoue les actions sur le dépôt, comme la feuille de recette : « Annuler » est tenu par l'écran ouvert.
    private fun replay(input: JsonObject): JsonElement {
        val store = store()
        val stepCount = input.getValue("stepCount").jsonPrimitive.int
        var revision = input.getValue("revision").jsonPrimitive.long
        var progress = store.progressFor(ID, revision)
        var undo: RecipeProgress? = null
        input.getValue("actions").jsonArray.map { it.jsonObject }.forEach { a ->
            when (a.getValue("action").jsonPrimitive.content) {
                "toggleIngredient" -> {
                    progress = store.toggleIngredient(ID, revision, a.index())
                }

                "toggleStep" -> {
                    progress = store.toggleStep(ID, revision, a.index())
                }

                "open" -> {
                    revision = a.getValue("revision").jsonPrimitive.long
                    progress = store.progressFor(ID, revision)
                    undo = null
                }

                "reset" -> {
                    undo = store.reset(ID)
                    progress = RecipeProgress(ID, revision)
                }

                "undoReset" -> {
                    undo?.let {
                        store.restore(it)
                        progress = it
                    }
                    undo = null
                }

                else -> {
                    error("action inconnue : $a")
                }
            }
        }
        // Ce qui est relu du disque doit être ce que l'écran montre.
        assertEquals(
            progress.copy(updatedAt = Instant.EPOCH),
            store.progressFor(ID, revision).copy(updatedAt = Instant.EPOCH),
        )
        return JsonObject(
            mapOf(
                "revision" to JsonPrimitive(progress.revision),
                "checkedIngredients" to ints(progress.checkedIngredients),
                "checkedSteps" to ints(progress.checkedSteps),
                "currentStepIndex" to (progress.currentStepIndex(stepCount)?.let(::JsonPrimitive) ?: JsonNull),
                "isFinished" to JsonPrimitive(progress.isFinished(stepCount)),
            ),
        )
    }

    private fun JsonObject.index() = getValue("index").jsonPrimitive.int

    private fun prune(input: JsonObject): JsonElement {
        val store = store()
        input.getValue("stored").jsonArray.forEach { store.toggleStep(it.jsonPrimitive.content, 1, 0) }
        store.prune(
            input
                .getValue("keeping")
                .jsonArray
                .map { it.jsonPrimitive.content }
                .toSet(),
        )
        return JsonArray(store.storedEntryIds().map(::JsonPrimitive))
    }

    @Test
    fun checksSurviveANewStoreAndCarryTheirDate() {
        store().toggleIngredient(ID, 2, 1)
        store().toggleStep(ID, 2, 0)
        val reloaded = store().progressFor(ID, 2)
        assertEquals(listOf(1), reloaded.checkedIngredients)
        assertEquals(listOf(0), reloaded.checkedSteps)
        assertEquals(clock.instant(), reloaded.updatedAt)
    }

    @Test
    fun checksAreStoredPerAccountUnderTheMenusCacheKey() {
        store().toggleStep(ID, 1, 0)
        assertTrue(prefs.getString("progress.a", null)!!.contains(ID))
        account = "b"
        assertEquals(emptyList<Int>(), store().progressFor(ID, 1).checkedSteps)
    }

    @Test
    fun signOutPurgeOfTheMenusCacheClearsChecks() {
        store().toggleStep(ID, 1, 0)
        prefs.edit().clear().commit()
        assertEquals(emptyList<Int>(), store().progressFor(ID, 1).checkedSteps)
    }

    @Test
    fun oldChecksAreNeverDroppedByAge() {
        val old =
            RecipeProgressStore(prefs, { account }, Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC))
        old.toggleStep(ID, 1, 0)
        store().prune(setOf(ID))
        assertEquals(listOf(0), store().progressFor(ID, 1).checkedSteps)
    }

    /** Parts ou date changées par un proche (#229) : le minuteur d'une étape inchangée continue, avec sa coche. */
    @Test
    fun aModifiedMealKeepsTheTimersOfUnchangedSteps() {
        val spy = NotificationSpy()
        val store = RecipeProgressStore(prefs, { account }, clock, spy)
        val steps = listOf("Enfourner 45 min.", "Laisser reposer 10 min.", "Servir.")
        store.toggleIngredient(ID, 1, 0)
        store.toggleStep(ID, 1, 2)
        val baking = store.toggleStep(ID, 1, 0, 2700, "Gâteau", "Étape 1", steps[0]).stepTimers.getValue(0)
        val resting = store.toggleStep(ID, 1, 1, 600, "Gâteau", "Étape 2", steps[1]).stepTimers.getValue(1)

        assertEquals(emptyList<RecipeStoppedTimer>(), store.prune(setOf(ID), mapOf(ID to 2L), mapOf(ID to steps)))
        val moved = store.progressFor(ID, 2, steps)
        assertEquals(mapOf(0 to baking, 1 to resting), moved.stepTimers)
        assertEquals(listOf(0, 1), moved.checkedSteps)
        assertEquals(emptyList<Int>(), moved.checkedIngredients)
        assertEquals(emptySet<UUID>(), spy.cancelled)
        // Reposés pour la nouvelle révision, par le nettoyage seulement.
        assertEquals(listOf(baking.id, resting.id, baking.id, resting.id), spy.scheduled)

        val edited = listOf(steps[0], "Laisser reposer 20 min.", steps[2])
        assertEquals(
            listOf(RecipeStoppedTimer(resting.id, "Gâteau", 2, removed = false)),
            store.prune(setOf(ID), mapOf(ID to 3L), mapOf(ID to edited)),
        )
        assertEquals(setOf(resting.id), spy.cancelled)
        assertEquals(mapOf(0 to baking), store.progressFor(ID, 3, edited).stepTimers)

        assertEquals(
            listOf(RecipeStoppedTimer(baking.id, "Gâteau", 1, removed = true)),
            store.prune(emptySet()),
        )
        assertEquals(setOf(resting.id, baking.id), spy.cancelled)
        assertEquals(emptyList<String>(), store.storedEntryIds())
    }

    /** Copie favorite retirée, même après une relance : l'arrêt nomme les favoris, pas le menu (#325). */
    @Test
    fun aRemovedCopyIsToldApartFromARemovedMeal() {
        val copy = "$ID-copie"
        val meal = store().toggleStep(ID, 1, 0, 2700, "Gâteau").stepTimers.getValue(0)
        val favorite = store().toggleStep(copy, MenuFavorite.REVISION, 1, 600, "Soupe").stepTimers.getValue(1)
        assertEquals(
            setOf(
                RecipeStoppedTimer(meal.id, "Gâteau", 1, removed = true),
                RecipeStoppedTimer(favorite.id, "Soupe", 2, removed = true, favorite = true),
            ),
            store().prune(emptySet()).toSet(),
        )
    }

    /** Recette ouverte avant tout nettoyage : même règle que [RecipeProgressStore.prune]. */
    @Test
    fun openingAModifiedMealKeepsOnlyTheTimersOfUnchangedSteps() {
        val spy = NotificationSpy()
        val store = RecipeProgressStore(prefs, { account }, clock, spy)
        val kept = store.toggleStep(ID, 1, 0, 60, step = "Cuire 1 min").stepTimers.getValue(0)
        val lost = store.toggleStep(ID, 1, 1, 60, step = "Reposer 1 min").stepTimers.getValue(1)
        assertEquals(mapOf(0 to kept), store.progressFor(ID, 2, listOf("Cuire 1 min")).stepTimers)
        assertEquals(setOf(lost.id), spy.cancelled)
        assertEquals(listOf(kept.id, lost.id, kept.id), spy.scheduled)
    }

    /** Un minuteur déjà terminé n'est pas annoncé comme arrêté ; son alerte affichée est retirée. */
    @Test
    fun anExpiredTimerIsRemovedWithoutNotice() {
        val spy = NotificationSpy()
        val timer =
            RecipeProgressStore(prefs, { account }, clock, spy)
                .toggleStep(ID, 1, 0, 60, step = "Cuire 1 min")
                .stepTimers
                .getValue(0)
        val later = Clock.offset(clock, Duration.ofMinutes(2))
        val stopped = RecipeProgressStore(prefs, { account }, later, spy).prune(emptySet())
        assertEquals(emptyList<RecipeStoppedTimer>(), stopped)
        assertEquals(setOf(timer.id), spy.cancelled)
    }

    private class NotificationSpy : RecipeStepNotifying {
        val cancelled = mutableSetOf<UUID>()
        val scheduled = mutableListOf<UUID>()

        override fun schedule(
            account: String,
            entry: String,
            index: Int,
            timer: RecipeStepTimer,
        ) {
            scheduled += timer.id
        }

        override fun cancel(id: UUID) {
            cancelled += id
        }
    }

    @Test
    fun corruptStorageStartsEmpty() {
        prefs.edit().putString("progress.a", "pas du JSON").commit()
        assertEquals(RecipeProgress(ID, 1), store().progressFor(ID, 1))
        assertNull(store().reset(ID))
    }

    private companion object {
        const val ID = "3f0c3a52-8f53-4c1e-9b8e-1c1f2a3b4c5d"
    }
}
