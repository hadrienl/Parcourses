package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.network.StoredSessionAccount
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.util.UUID

/** Alerte d'un minuteur touchée (#243) : ce qui s'ouvre, selon l'écran, le compte et les menus reçus. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w360dp-h740dp-xxhdpi")
class RecipeNotificationHostTest {
    @get:Rule
    val rule = createComposeRule()

    private val gratin = UUID.randomUUID().toString()
    private val curry = UUID.randomUUID().toString()
    private val gateway = MenusStateTest.MenusGateway(snapshot(gratin to 1, curry to 1))
    private val preferences =
        RuntimeEnvironment.getApplication().getSharedPreferences("menus", Context.MODE_PRIVATE)
    private val router = RecipeNotificationRouter()
    private lateinit var navigation: AppNavigation
    private lateinit var menus: MenusState
    private var ready by mutableStateOf(true)
    private var sessionLost by mutableStateOf(false)

    private fun snapshot(
        vararg dishes: Pair<String, Int>,
        favorite: String? = null,
    ) = Json
        .parseToJsonElement(
            """{"calendars":[{"id":"cal","name":"Menus","role":"owner"}],"entries":[${
                dishes.joinToString { (id, revision) ->
                    """{"id":"$id","calendar_id":"cal","date":"${LocalDate.now()}","servings":2,
                        "revision":$revision,"recipe":{"name":"Plat $id","recipeIngredient":[],"recipeInstructions":[${
                        (1..40).joinToString { step -> """{"text":"Étape numéro $step, remuer doucement."}""" }
                    }]}}"""
                }
            }],"favorites":[${
                favorite?.let {
                    """{"id":"$it","servings":2,"created_at":"2026-12-01T10:00:00Z","recipe":{"name":"Copie",
                        "recipeIngredient":[],"recipeInstructions":[{"text":"Cuire"}]}}"""
                }.orEmpty()
            }]}""",
        ).jsonObject

    private fun alert(
        entry: String = gratin,
        step: Int = STEP,
        account: String = gateway.account.toString(),
    ) = RecipeDestination(
        accountId = account,
        entryId = entry,
        revision = 1,
        source = RecipeDestination.STEP_TIMER,
        stepIndex = step,
    )

    @Before
    fun setUp() {
        preferences.edit().clear().commit()
        rule.mainClock.autoAdvance = true
    }

    private fun show(before: () -> Unit = {}) {
        menus = MenusState(gateway, preferences, {})
        before()
        rule.setContent {
            navigation = rememberAppNavigation()
            ParcoursesTheme {
                CookingRecipe(navigation, menus)
                RecipeNotificationHost(router, navigation, menus, ready, sessionLost)
            }
        }
    }

    private fun awaitRecipe() =
        rule.waitUntil(10_000) { rule.onAllNodesWithTag(TAG_RECIPE_DETAIL).fetchSemanticsNodes().isNotEmpty() }

    private fun awaitStep(step: Int) {
        rule.waitUntil(10_000) { rule.onAllNodesWithTag(recipeStepTag(step)).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        rule.onNodeWithTag(recipeStepTag(step)).assertIsDisplayed()
        rule.runOnIdle { assertNull("montrée une seule fois", navigation.stepTarget) }
    }

    private fun awaitText(text: String) =
        rule.waitUntil(10_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    /** À froid : la notification attend la reprise du lancement, puis ouvre le jour du plat et sa recette à l'étape. */
    @Test
    fun aColdStartWaitsThenOpensTheRecipeAtItsStep() {
        ready = false
        router.receive(alert())
        show()
        rule.waitForIdle()
        assertNotNull(router.pending.value)
        rule.runOnIdle { ready = true }
        awaitStep(STEP)
        rule.runOnIdle {
            assertNull("consommée", router.pending.value)
            assertEquals(gratin, navigation.recipe)
            assertEquals(AppTab.Menus, navigation.tab)
            assertTrue(navigation.current is Route.MenuDay)
        }
    }

    /** Copie favorite (#235) : ouverte dans le carnet ; retirée après confirmation, elle se ferme sans message. */
    @Test
    fun aFavoriteOpensInTheBookAndClosesOnceRemoved() {
        gateway.snapshot = snapshot(gratin to 1, favorite = curry)
        show()
        rule.runOnIdle { router.receive(alert(entry = curry, step = 0).copy(revision = 0, favoriteId = curry)) }
        awaitRecipe()
        rule.runOnIdle {
            assertEquals(curry, navigation.recipe)
            assertEquals(AppTab.Recipes, navigation.tab)
        }
        rule.onNodeWithTag(TAG_RECIPE_FAVORITE).performClick()
        rule.onNodeWithText("La recette enregistrée dans vos favoris sera supprimée.").assertIsDisplayed()
        assertTrue("favorite_remove" !in gateway.done)
        gateway.onDone = { if (it == "favorite_remove") gateway.snapshot = snapshot(gratin to 1) }
        rule.onNodeWithTag(TAG_RECIPE_FAVORITE_REMOVE).performClick()
        rule.waitUntil(10_000) { navigation.recipe == null }
        rule.waitForIdle()
        assertTrue("favorite_remove" in gateway.done)
        rule.onNodeWithText("Cette recette n'est plus au menu").assertDoesNotExist()
    }

    @Test
    fun aRefusedFavoriteSaysWhy() {
        gateway.failing += "favorite_add"
        show()
        rule.runOnIdle { router.receive(alert()) }
        awaitRecipe()
        rule.onNodeWithTag(TAG_RECIPE_FAVORITE).performClick()
        awaitText("Favori non enregistré")
        rule.onNodeWithText("Vérifiez la connexion, puis réessayez.").assertIsDisplayed()
    }

    @Test
    fun theOpenRecipeMovesToTheStepWithoutReopening() {
        show()
        rule.runOnIdle { router.receive(alert()) }
        awaitStep(STEP)
        val stack = rule.runOnIdle { navigation.stack(AppTab.Menus).toList() }
        rule.runOnIdle { router.receive(alert(step = 0)) }
        awaitStep(0)
        rule.onNodeWithTag(recipeStepTag(STEP)).assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(gratin, navigation.recipe)
            assertEquals(stack, navigation.stack(AppTab.Menus).toList())
        }
    }

    @Test
    fun anotherRecipeLeavesItsPlace() {
        show()
        rule.runOnIdle { router.receive(alert(entry = curry, step = 0)) }
        awaitRecipe()
        rule.runOnIdle { router.receive(alert()) }
        rule.waitUntil(10_000) { navigation.recipe == gratin }
        awaitStep(STEP)
    }

    /** Pendant les courses : par-dessus, sans question ; la fermer ramène aux courses. */
    @Test
    fun shoppingStaysUnderTheRecipe() {
        show()
        val shopping = Route.Shopping("list", "store")
        rule.runOnIdle {
            navigation.openList("list")
            navigation.lists.add(shopping)
            router.receive(alert())
        }
        awaitStep(STEP)
        rule.runOnIdle {
            assertEquals(AppTab.Lists, navigation.tab)
            assertEquals(shopping, navigation.current)
        }
        rule.onNodeWithContentDescription("Fermer").performClick()
        rule.waitUntil(10_000) { navigation.recipe == null }
        rule.runOnIdle { assertEquals(shopping, navigation.current) }
        rule.onNodeWithTag(TAG_RECIPE_DETAIL).assertDoesNotExist()
    }

    /** Rappel d'une recette (#235) touché pendant les courses : par-dessus aussi, plat ou copie. */
    @Test
    fun aFavoriteReminderCoversShopping() {
        gateway.snapshot = snapshot(gratin to 1, favorite = curry)
        show()
        val shopping = Route.Shopping("list", "store")
        val reminder =
            alert().copy(source = RecipeDestination.FAVORITE_REMINDER, stepIndex = null)
        rule.runOnIdle {
            navigation.openList("list")
            navigation.lists.add(shopping)
            router.receive(reminder)
        }
        awaitRecipe()
        rule.runOnIdle {
            assertEquals(gratin, navigation.recipe)
            router.receive(reminder.copy(entryId = curry, favoriteId = curry, revision = 0))
        }
        rule.waitUntil(10_000) { navigation.recipe == curry }
        rule.runOnIdle {
            assertEquals(AppTab.Lists, navigation.tab)
            assertEquals(shopping, navigation.current)
        }
    }

    /** Rappel de la veille (#230) : le jour du plat, puis sa recette, sans viser d'étape. */
    @Test
    fun aStartReminderOpensItsRecipe() {
        show()
        rule.runOnIdle { router.receive(startReminder(gratin)) }
        awaitRecipe()
        rule.runOnIdle {
            assertEquals(gratin, navigation.recipe)
            assertNull(navigation.stepTarget)
            assertEquals(AppTab.Menus, navigation.tab)
            assertTrue(navigation.current is Route.MenuDay)
        }
    }

    /** Plat supprimé, ou calendrier qui n'est plus partagé : les menus relus ne le contiennent pas. */
    @Test
    fun aStartReminderWithoutItsRecipeReturnsToTheMenus() {
        show()
        rule.runOnIdle { router.receive(startReminder(UUID.randomUUID().toString())) }
        awaitText("Recette indisponible")
        rule.runOnIdle {
            assertNull(navigation.recipe)
            assertNull("consommé", router.pending.value)
            assertEquals(AppTab.Menus, navigation.tab)
        }
    }

    private fun startReminder(entry: String) =
        RecipeDestination(gateway.account.toString(), entryId = entry, source = RecipeDestination.START_REMINDER)

    /** Dialogue des menus ouvert (partage, saisie) : la recette se pose par-dessus, il reste dessous. */
    @Test
    fun anOpenMenusDialogIsKeptUnderTheRecipe() {
        show { menus.dialog = "share" }
        rule.runOnIdle { router.receive(alert()) }
        awaitStep(STEP)
        rule.runOnIdle {
            assertEquals("share", menus.dialog)
            assertEquals(AppTab.Today, navigation.tab)
        }
    }

    @Test
    fun aChangedRecipeOpensAtItsBeginning() {
        gateway.snapshot = snapshot(gratin to 2)
        show()
        rule.runOnIdle { router.receive(alert()) }
        awaitRecipe()
        rule.waitUntil(10_000) { navigation.stepTarget == null }
        rule.waitForIdle()
        rule.onNodeWithTag(recipeStepTag(STEP)).assertDoesNotExist()
        rule.onNodeWithTag(recipeStepTag(0)).assertExists()
    }

    @Test
    fun aRemovedMealGoesBackToMenusWithAMessage() {
        gateway.snapshot = snapshot(curry to 1)
        show()
        rule.runOnIdle { router.receive(alert()) }
        awaitText(UNAVAILABLE)
        rule.runOnIdle {
            assertNull(navigation.recipe)
            assertEquals(AppTab.Menus, navigation.tab)
        }
        rule.onNodeWithText("OK").performClick()
        rule.onNodeWithText(UNAVAILABLE).assertDoesNotExist()
        rule.runOnIdle { assertNull(router.pending.value) }
    }

    /** Ouverte, puis retirée du calendrier : un seul message, celui de la recette ouverte. */
    @Test
    fun anOpenRecipeRemovedMeanwhileSaysSoOnce() {
        show()
        rule.runOnIdle { router.receive(alert()) }
        awaitStep(STEP)
        gateway.snapshot = snapshot(curry to 1)
        rule.runOnIdle { router.receive(alert()) }
        rule.waitUntil(10_000) { router.pending.value == null && navigation.recipe == null }
        rule.waitForIdle()
        val messages =
            listOf(UNAVAILABLE, "Cette recette n'est plus au menu").sumOf {
                rule.onAllNodesWithText(it).fetchSemanticsNodes().size
            }
        assertEquals(1, messages)
    }

    @Test
    fun anotherAccountOrALostSessionOpensNothing() {
        show()
        rule.runOnIdle { router.receive(alert(account = UUID.randomUUID().toString())) }
        awaitText(UNAVAILABLE)
        rule.onNodeWithText("OK").performClick()
        rule.runOnIdle {
            assertNull(navigation.recipe)
            sessionLost = true
            router.receive(alert())
        }
        awaitText(UNAVAILABLE)
        rule.runOnIdle { assertNull(navigation.recipe) }
    }

    /** Session refusée par la relecture elle-même, à froid comme à chaud : ni recette gardée, ni « connexion lente ». */
    @Test
    fun aSessionRefusedByTheServerOpensNothing() {
        gateway.isSignedOut = true
        show()
        rule.runOnIdle { router.receive(alert()) }
        awaitText(UNAVAILABLE)
        rule.onNodeWithText("OK").performClick()

        gateway.isSignedOut = false
        rule.runOnIdle { router.receive(alert()) }
        awaitStep(STEP)
        gateway.isSignedOut = true
        rule.runOnIdle { router.receive(alert()) }
        awaitText(UNAVAILABLE)
        rule.runOnIdle { assertNull(navigation.recipe) }
    }

    /** Connexion en cours : la notification attend qu'elle soit finie. */
    @Test
    fun theRecipeWaitsForTheSignIn() {
        show()
        rule.runOnIdle {
            navigation.present(Route.SignIn())
            router.receive(alert())
        }
        rule.waitForIdle()
        rule.runOnIdle {
            assertNull(navigation.recipe)
            assertNotNull(router.pending.value)
            navigation.overlay.clear()
        }
        awaitStep(STEP)
    }

    /** Serveur muet : la recette gardée sur l'appareil s'ouvre après trois secondes, compte compris. */
    @Test
    fun aSlowServerFallsBackToTheDeviceCopy() {
        gateway.stored = StoredSessionAccount(gateway.account, "anne@exemple.test")
        preferences.edit().putString(gateway.account.toString(), gateway.snapshot.toString()).commit()
        gateway.gates["snapshot"] = CompletableDeferred()
        show()
        rule.runOnIdle { router.receive(alert()) }
        awaitStep(STEP)
        // La lecture n'est pas abandonnée : sa réponse met la recette ouverte à jour.
        gateway.snapshot = snapshot(gratin to 2)
        rule.runOnIdle { gateway.gates.getValue("snapshot").complete(Unit) }
        rule.waitUntil(10_000) { menus.entries.singleOrNull()?.revision == 2L }
    }

    @Test
    fun aRecipeUnknownToTheDeviceIsNotSaidGoneWithoutTheServer() {
        gateway.stored = StoredSessionAccount(gateway.account, "anne@exemple.test")
        gateway.isOffline = true
        show()
        rule.runOnIdle { router.receive(alert()) }
        awaitText("Recette pas encore chargée")
        rule.onNodeWithText(UNAVAILABLE).assertDoesNotExist()
    }

    private companion object {
        const val STEP = 30
        const val UNAVAILABLE = "Recette indisponible"
    }
}
