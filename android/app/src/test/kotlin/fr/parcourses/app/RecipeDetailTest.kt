package fr.parcourses.app

import android.Manifest
import android.app.Application
import android.content.Context
import android.provider.Settings
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuRecipe
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Parcours de la recette en cuisine (#184) : cases, étape en cours, reprise, Recommencer, écran allumé, TalkBack. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RecipeDetailTest {
    @get:Rule
    val rule = createComposeRule()

    private val prefs =
        RuntimeEnvironment.getApplication().getSharedPreferences("menus", Context.MODE_PRIVATE).also {
            it.edit().clear().commit()
        }
    private var store = RecipeProgressStore(prefs, { "a" })
    private lateinit var view: View
    private var open by mutableStateOf(true)
    private var entry by mutableStateOf(entry(revision = 1))
    private var kitchen by mutableStateOf(RecipeKitchen())

    private fun entry(
        revision: Int,
        first: String = "Éplucher l’oignon.",
        second: String = "Chauffer l’huile.",
    ) = Json.parseToJsonElement(
        """
        {"id":"e1","revision":$revision,"date":"2026-12-10","servings":4,"recipe":{"name":"Spaghetti bolognaise",
        "recipeIngredient":[
          {"name":"Bœuf haché 5 % MG","value":125,"unitCode":"GRM"},
          {"name":"Tomates concassées","value":200,"unitCode":"GRM"},
          {"name":"Oignon jaune","value":0.5,"unitCode":"C62"},
          {"name":"Gousse d’ail","value":1,"unitCode":"C62"}],
        "recipeInstructions":[{"text":"$first"},{"text":"$second"},
          {"text":"Faire dorer le bœuf."},{"text":"Servir."}]}}
        """.trimIndent(),
    ) as JsonObject

    private fun show() {
        rule.setContent {
            view = LocalView.current
            ParcoursesTheme {
                if (open) {
                    RecipeDetail(
                        entry,
                        RecipeDetailMode.Cooking,
                        store,
                        close = { open = false },
                        kitchen = kitchen,
                    )
                }
            }
        }
    }

    private fun ingredient(i: Int): SemanticsNodeInteraction {
        scrollTo(recipeIngredientTag(i))
        return rule.onNodeWithTag(recipeIngredientTag(i))
    }

    private fun step(i: Int): SemanticsNodeInteraction {
        scrollTo(recipeStepTag(i))
        return rule.onNodeWithTag(recipeStepTag(i))
    }

    private fun scrollTo(tag: String) {
        rule
            .onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .performScrollToNode(hasTestTag(tag))
    }

    /** Écart 14 : nom de la recette en titre de la barre, jour en sous-titre, comme le titre de barre d'iOS. */
    @Test
    fun theBarNamesTheRecipeAndItsDay() {
        show()
        rule
            .onNode(hasTestTag(TAG_RECIPE_BAR_TITLE))
            .assert(hasAnyDescendant(hasText("Spaghetti bolognaise")))
            .assert(hasAnyDescendant(hasText("Jeudi 10 déc.")))
        // Défilée jusqu'aux étapes : l'en-tête est parti, la barre garde le nom.
        step(3)
        rule.onNode(hasTestTag(TAG_RECIPE_BAR_TITLE)).assert(hasAnyDescendant(hasText("Spaghetti bolognaise")))
    }

    /** La liste passe derrière les commandes fixes et son dernier élément se dégage de la barre d'étapes. */
    @Test
    fun cookingScrollsBehindBothBars() {
        show()
        val list = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        val viewport = list.getUnclippedBoundsInRoot()
        val title = rule.onNodeWithTag(TAG_RECIPE_BAR_TITLE).getUnclippedBoundsInRoot()
        val footer = rule.onNodeWithText("Étape faite").getUnclippedBoundsInRoot()
        assertTrue(viewport.top < title.top)
        assertTrue(viewport.bottom > footer.bottom)
        list.performScrollToIndex(10)
        val last = rule.onNodeWithTag(recipeStepTag(3)).getUnclippedBoundsInRoot()
        assertTrue(last.bottom <= footer.top)
    }

    /** Même traitement pour la fiche consultée pendant les courses. */
    @Test
    fun shoppingRecipeScrollsBehindItsHeader() {
        rule.setContent {
            ParcoursesTheme { RecipeDetail(entry, RecipeDetailMode.Shopping, null, close = {}) }
        }
        val list = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        val title = rule.onNodeWithText("Spaghetti bolognaise").getUnclippedBoundsInRoot()
        assertTrue(list.getUnclippedBoundsInRoot().top <= title.top)
        val first = rule.onNodeWithTag(recipeIngredientTag(0)).getUnclippedBoundsInRoot()
        assertTrue(first.top >= title.bottom)
    }

    private fun reopen() {
        open = false
        rule.waitForIdle()
        open = true
        rule.waitForIdle()
    }

    @Test
    fun checksAreKeptWhenTheRecipeIsReopenedAndTheNextStepIsCurrent() {
        show()
        listOf(0, 2, 3).forEach { ingredient(it).performClick() }
        step(0).performClick()
        step(1).performClick()
        reopen()
        ingredient(0).assertIsOn()
        ingredient(1).assertIsOff()
        step(1).assertIsOn()
        step(2)
            .assertIsOff()
            .assert(hasContentDescription("Étape 3 sur 4, en cours. Faire dorer le bœuf."))
        rule.onNodeWithText("2 sur 4", useUnmergedTree = true).assertExists()
        rule.onNodeWithContentDescription("Étapes, 2 sur 4 faites").assertExists()
    }

    @Test
    fun twoTimerBarsReopenAndUncheckingRemovesOnlyOne() {
        entry = entry(1, first = "Enfourner 45 min.", second = "Laisser reposer 10 min.")
        show()
        step(0).performClick()
        step(1).performClick()
        val baking = store.progressFor("e1", 1).stepTimers.getValue(0)
        val resting = store.progressFor("e1", 1).stepTimers.getValue(1)
        assertTrue(baking.endsAt > resting.endsAt)

        reopen()
        for (number in 1..2) {
            scrollTo("recipe_timer_$number")
            rule
                .onNodeWithTag("recipe_timer_$number")
                .assert(hasContentDescription("Minuteur de l’étape $number, ", substring = true))
                // Changés chaque seconde, ils feraient relire la barre en boucle par TalkBack.
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ProgressBarRangeInfo))
        }

        step(1).performClick()
        rule.onNodeWithTag("recipe_timer_2").assertDoesNotExist()
        assertEquals(mapOf(0 to baking), store.progressFor("e1", 1).stepTimers)
    }

    /** Dernière étape avec une durée : la question des minuteurs passe seule, celle du rappel (#235) ne s'empile pas. */
    @Test
    @Config(sdk = [33])
    fun oneNotificationQuestionAtATimeWhenTheLastStepStartsATimer() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        context
            .getSharedPreferences("recipe_start", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        store = RecipeProgressStore(prefs, { "a" }, notifications = RecipeStepNotifications(context))
        entry = entry(1, first = "Enfourner 45 min.")
        kitchen = RecipeKitchen(favorite = RecipeFavoriteControl(isFavorite = false, reminds = true))
        show()
        listOf(1, 2, 3, 0).forEach { step(it).performClick() }
        rule.onNodeWithText("Être prévenu à la fin ?").assertIsDisplayed()
        rule.onNodeWithText("Un rappel après la recette ?").assertDoesNotExist()
        rule.onNodeWithText("Pas maintenant").performClick()
        // La réponse aux minuteurs vaut pour le rappel.
        rule.onNodeWithText("Un rappel après la recette ?").assertDoesNotExist()
    }

    /** Rotation pendant la question du rappel : elle est encore là, pour cette recette terminée. */
    @Test
    @Config(sdk = [33])
    fun aRotationKeepsTheReminderQuestion() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        context
            .getSharedPreferences("recipe_start", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        kitchen = RecipeKitchen(favorite = RecipeFavoriteControl(isFavorite = false, reminds = true))
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            ParcoursesTheme { RecipeDetail(entry, RecipeDetailMode.Cooking, store, close = {}, kitchen = kitchen) }
        }
        (0..3).forEach { step(it).performClick() }
        rule.onNodeWithText("Un rappel après la recette ?").assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Un rappel après la recette ?").assertIsDisplayed()
    }

    /** Sans minuteur, la fin de la recette pose sa propre question, une fois. */
    @Test
    @Config(sdk = [33])
    fun theEndAsksForTheReminderOnce() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        context
            .getSharedPreferences("recipe_start", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        kitchen = RecipeKitchen(favorite = RecipeFavoriteControl(isFavorite = false, reminds = true))
        show()
        (0..3).forEach { step(it).performClick() }
        rule.onNodeWithText("Un rappel après la recette ?").assertIsDisplayed()
        rule.onNodeWithText("Pas maintenant").performClick()
        step(3).performClick()
        step(3).performClick()
        rule.onNodeWithText("Un rappel après la recette ?").assertDoesNotExist()
    }

    /** « Pas maintenant » pour le rappel de la veille (#225) n'empêche ni la question des minuteurs ni l'avertissement. */
    @Test
    @Config(sdk = [33])
    fun deniedNotificationsAreAskedOnceForTimersThenShownUnderTheActiveTimer() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val asked = context.getSharedPreferences("recipe_start", Context.MODE_PRIVATE)
        asked
            .edit()
            .clear()
            .putBoolean("permissionAsked", true)
            .commit()
        store = RecipeProgressStore(prefs, { "a" }, notifications = RecipeStepNotifications(context))
        entry = entry(1, first = "Enfourner 45 min.")
        show()
        step(0).performClick()
        rule.onNodeWithText("Être prévenu à la fin ?").assertIsDisplayed()
        rule.onNodeWithText("Pas maintenant").performClick()
        assertTrue(asked.getBoolean(TIMER_ASKED, false))
        // Puis la fenêtre des alarmes (#308), si leur accès manque aussi.
        rule.onNodeWithText("Pas maintenant").performClick()

        scrollTo("recipe_timer_alerts_off_1")
        rule.onNodeWithText("Notifications désactivées · Réglages").performClick()
        val settings = shadowOf(context).nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, settings.action)
        assertEquals(context.packageName, settings.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        step(0).performClick()
        rule.onNodeWithText("Notifications désactivées · Réglages").assertDoesNotExist()
    }

    @Test
    fun expiredTimerIsFinishedWhenOpenedFromLocalStorage() {
        entry = entry(1, first = "Attendre 1 s.")
        RecipeProgressStore(prefs, { "a" }, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC))
            .toggleStep("e1", 1, 0, 1)
        show()
        scrollTo("recipe_timer_1")
        rule
            .onNodeWithTag("recipe_timer_1")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Terminé"))
        step(0).assertIsOn()
    }

    @Test
    fun rowsAreCheckboxesWithSpokenQuantitiesAndCountedHeadings() {
        show()
        ingredient(0)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
            .assert(hasContentDescription("Bœuf haché 5 % MG, 500 grammes"))
        ingredient(0).performClick()
        rule.onNodeWithContentDescription("Ingrédients, 1 sur 4 cochés").assertExists()
        step(0)
        rule.onNodeWithContentDescription("Étapes, 0 sur 4 faites").assertExists()
        step(0).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
    }

    @Test
    fun screenStaysOnFromOpeningUntilTheRecipeIsFinishedOrClosed() {
        show()
        rule.waitForIdle()
        assertTrue("écran allumé dès l'ouverture", view.keepScreenOn)
        (0..3).forEach { step(it).performClick() }
        rule.onNodeWithTag(TAG_RECIPE_FINISHED).assertIsDisplayed()
        rule.onNodeWithText("Recette terminée").assertIsDisplayed()
        assertFalse("relâché à la fin", view.keepScreenOn)
        step(3).performClick()
        rule.waitForIdle()
        assertTrue(view.keepScreenOn)
        open = false
        rule.waitForIdle()
        assertFalse("relâché à la fermeture", view.keepScreenOn)
    }

    @Test
    fun restartClearsChecksAndUndoBringsThemBack() {
        show()
        ingredient(1).performClick()
        step(0).performClick()
        scrollTo(TAG_RECIPE_RESET)
        rule.onNodeWithTag(TAG_RECIPE_RESET).assertIsEnabled().performClick()
        ingredient(1).assertIsOff()
        assertEquals(emptyList<Int>(), store.progressFor("e1", 1).checkedSteps)
        rule.onNodeWithText("Coches effacées").assertIsDisplayed()
        rule.onNodeWithText("Annuler").performClick()
        ingredient(1).assertIsOn()
        assertEquals(listOf(0), store.progressFor("e1", 1).checkedSteps)
    }

    /** « Recommencer » reste en place sans coche, désactivé (#235 : il n'est plus dans un menu « … »). */
    @Test
    fun restartIsDisabledWithoutChecks() {
        show()
        scrollTo(TAG_RECIPE_RESET)
        rule.onNodeWithTag(TAG_RECIPE_RESET).assertIsNotEnabled()
        rule.onNodeWithText("Coches sur ce téléphone seulement.").assertExists()
    }

    @Test
    fun theHeartSaysItsStateAndWaitsForTheServer() {
        var toggles = 0
        kitchen = RecipeKitchen(favorite = RecipeFavoriteControl(isFavorite = false, toggle = { toggles++ }))
        show()
        val heart = rule.onNodeWithTag(TAG_RECIPE_FAVORITE)
        heart
            .assertContentDescriptionEquals("Favori")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Pas dans les favoris"))
            .performClick()
        assertEquals(1, toggles)
        kitchen = RecipeKitchen(favorite = RecipeFavoriteControl(isFavorite = true, busy = true))
        heart
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Dans les favoris"))
            .assertIsNotEnabled()
    }

    /** Fin de recette : « C'était bon ? », puis un simple état ; la fin et la reprise suivent pour le rappel. */
    @Test
    fun theEndOffersToKeepTheRecipe() {
        var toggles = 0
        val finishes = mutableListOf<Boolean>()
        val control =
            RecipeFavoriteControl(isFavorite = false, toggle = { toggles++ }, onFinished = { finishes += it })
        kitchen = RecipeKitchen(favorite = control)
        show()
        (0..3).forEach { step(it).performClick() }
        rule.waitForIdle()
        assertEquals(listOf(true), finishes)
        scrollTo(TAG_RECIPE_FINISHED)
        rule.onNodeWithText("C’était bon ? Ajouter aux favoris").performScrollTo().performClick()
        assertEquals(1, toggles)
        kitchen = RecipeKitchen(favorite = control.copy(isFavorite = true))
        rule.onNodeWithText("Dans vos favoris").assertExists()
        rule.onNodeWithTag(TAG_RECIPE_FINISHED_FAVORITE).assertHasNoClickAction()
        step(3).performClick()
        rule.waitForIdle()
        assertEquals(listOf(true, false), finishes)
    }

    /** Recette déjà terminée, rouverte : aucun nouveau rappel. */
    @Test
    fun reopeningAFinishedRecipeSchedulesNothing() {
        repeat(4) { store.toggleStep("e1", 1, it) }
        val finishes = mutableListOf<Boolean>()
        kitchen = RecipeKitchen(favorite = RecipeFavoriteControl(isFavorite = false, onFinished = { finishes += it }))
        show()
        rule.waitForIdle()
        assertEquals(emptyList<Boolean>(), finishes)
    }

    @Test
    fun finishedCardRestarts() {
        show()
        (0..3).forEach { step(it).performClick() }
        scrollTo(TAG_RECIPE_FINISHED)
        rule.onNodeWithTag(TAG_RECIPE_FINISHED).assertIsDisplayed()
        rule.onNodeWithText("Recommencer").performScrollTo().performClick()
        rule.onNodeWithTag(TAG_RECIPE_FINISHED).assertDoesNotExist()
        step(0).assertIsOff()
    }

    @Test
    fun aModifiedRecipeStartsAgainFromScratch() {
        show()
        ingredient(0).performClick()
        step(0).performClick()
        entry = entry(revision = 2)
        rule.waitForIdle()
        ingredient(0).assertIsOff()
        step(0).assertIsOff()
        assertEquals(emptyList<String>(), store.storedEntryIds())
    }

    /** Le focus reste sur le bouton : la nouvelle étape en cours s'annonce, même hors de l'écran. */
    @Test
    fun theBarMovesThroughTheStepsAndAnnouncesTheCurrentOne() {
        val accessibility =
            shadowOf(RuntimeEnvironment.getApplication().getSystemService(AccessibilityManager::class.java))
        accessibility.setEnabled(true)
        val said = {
            accessibility.sentAccessibilityEvents
                .filter { it.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT }
                .map { it.text.joinToString() }
        }
        show()
        rule.onNodeWithContentDescription("Étape précédente").assertIsNotEnabled()
        rule.onNodeWithText("Étape faite").performClick()
        rule.onNodeWithText("Étape faite").performClick()
        assertEquals(listOf(0, 1), store.progressFor("e1", 1).checkedSteps)
        rule.onNodeWithContentDescription("Étape précédente").performClick()
        assertEquals(listOf(0), store.progressFor("e1", 1).checkedSteps)
        val fromBar =
            listOf(
                "Étape 2 sur 4 en cours. Chauffer l’huile.",
                "Étape 3 sur 4 en cours. Faire dorer le bœuf.",
                "Étape 2 sur 4 en cours. Chauffer l’huile.",
            )
        assertEquals(fromBar, said())
        // Cochées dans la liste, elles se lisent sur place ; la fin, elle, s'annonce toujours.
        (1..3).forEach { step(it).performClick() }
        assertEquals(fromBar + "Recette terminée. Bon appétit !", said())
    }

    @Test
    fun theBarStartsTheTimerOfTheStepItChecks() {
        entry = entry(1, first = "Enfourner 45 min.")
        show()
        rule.onNodeWithText("Étape faite").performClick()
        assertEquals(setOf(0), store.progressFor("e1", 1).stepTimers.keys)
        scrollTo("recipe_timer_1")
        rule.onNodeWithTag("recipe_timer_1").performClick()
        step(0).assertIsOn()
    }

    /** Le minuteur s'ouvre au-dessus de l'étape suivante et la pousse : les deux restent à l'écran. */
    @Test
    fun aStartedTimerDoesNotPushTheCurrentStepOutOfSight() {
        entry = entry(1, first = "Enfourner 45 min.")
        show()
        // L'étape 2 affleure tout juste au-dessus de la barre.
        scrollTo(recipeStepTag(1))
        checkAndExpectTimerAndNextStep()
    }

    /** Barre touchée depuis le haut de la recette : l'étape suivante, loin dessous, n'est pas posée tout en haut. */
    @Test
    fun aCurrentStepFarBelowComesWithTheTimerAboveIt() {
        entry = entry(1, first = "Enfourner 45 min.")
        show()
        rule.onNodeWithTag(recipeStepTag(1)).assertDoesNotExist()
        val gap = checkAndExpectTimerAndNextStep()
        assertTrue("étape posée à $gap de la barre", gap < 48.dp)
    }

    /** Rend l'écart entre la nouvelle étape en cours et la barre. */
    private fun checkAndExpectTimerAndNextStep(): Dp {
        rule.onNodeWithText("Étape faite").performClick()
        rule.waitForIdle()
        val bar = rule.onNodeWithText("Étape faite").getUnclippedBoundsInRoot().top
        val step = rule.onNodeWithTag(recipeStepTag(1)).getUnclippedBoundsInRoot().bottom
        assertTrue("étape $step sous la barre $bar", step <= bar)
        rule.onNodeWithTag("recipe_timer_1").assertIsDisplayed()
        return bar - step
    }

    @Test
    fun theEndOpensTheNextDishOrGoesBack() {
        var opened: String? = null
        val next = MenuEntry("e2", "cal", "2026-12-11", 0, 4.0, MenuRecipe("Curry"))
        kitchen =
            RecipeKitchen(next, LocalDate.of(2026, 12, 10), backTitle = "Retour au carnet", onOpen = { opened = it.id })
        show()
        (0..3).forEach { step(it).performClick() }
        rule.onNodeWithText("Étape faite").assertDoesNotExist()
        scrollTo(TAG_RECIPE_FINISHED)
        rule.onNodeWithContentDescription("Demain soir : Curry").performScrollTo().performClick()
        assertEquals("e2", opened)
        rule.onNodeWithText("Retour au carnet").performScrollTo().performClick()
        rule.waitForIdle()
        assertFalse(open)
    }

    @Test
    fun shoppingModeIsReadOnly() {
        rule.setContent {
            ParcoursesTheme { RecipeDetail(entry, RecipeDetailMode.Shopping, null, close = {}) }
        }
        ingredient(0).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        rule.onNodeWithText("Étape faite").assertDoesNotExist()
        rule.onNodeWithTag(TAG_RECIPE_RESET).assertDoesNotExist()
        rule.onNodeWithTag(TAG_RECIPE_FAVORITE).assertDoesNotExist()
    }
}
