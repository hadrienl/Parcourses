package fr.parcourses.feature.lists

import android.graphics.Insets
import android.view.View
import android.view.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.repository.ListSummary
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.designsystem.SwipeAction
import fr.parcourses.core.designsystem.SwipeLane
import fr.parcourses.core.designsystem.TAG_SWIPE_ACTION
import fr.parcourses.core.designsystem.rememberSwipeLanes
import fr.parcourses.core.model.ListRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Balayage des lignes, comme sur iOS : vers le début de ligne, il révèle les actions sans rien faire seul ; aucun bouton
 * n'est visible avant. Le défilement, le geste retour du bord de l'écran et un geste interrompu ne font rien.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp")
class SwipeLaneTest {
    @get:Rule
    val rule = createComposeRule()

    private val toggled = mutableListOf<String>()
    private val deleted = mutableListOf<String>()
    private val opened = mutableListOf<String>()
    private val renamed = mutableListOf<String>()
    private val left = mutableListOf<String>()
    private lateinit var inputMode: InputModeManager
    private lateinit var view: View

    private val milk = ItemRow("1", "lait", "2", "dairy", "lait", isChecked = false)
    private val eggs = ItemRow("2", "œufs", null, "dairy", "oeufs", isChecked = false)

    private fun showItems(direction: LayoutDirection = LayoutDirection.Ltr) {
        val sections = listOf(ItemSection("dairy", "Crèmerie, œufs, ultra-frais", listOf(milk, eggs)))
        rule.setContent {
            inputMode = LocalInputModeManager.current
            view = LocalView.current
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                ParcoursesTheme {
                    ListDetailScreen(
                        state = ListDetailUiState(name = "Semaine", sections = sections, isLoaded = true),
                        input = TextFieldState(),
                        onSubmit = {},
                        onSuggestion = {},
                        onToggle = { toggled += it.id },
                        onDelete = { deleted += it.id },
                        onBack = {},
                        onDismissError = {},
                        onStartShopping = null,
                    )
                }
            }
        }
    }

    private fun showLists() {
        val lists =
            listOf(
                ListSummary("a", "Semaine", remaining = 2, total = 3),
                ListSummary(
                    "v",
                    "De Léa",
                    remaining = 1,
                    total = 1,
                    role = ListRole.Viewer,
                    sharedWith = listOf("Léa"),
                ),
            )
        rule.setContent {
            inputMode = LocalInputModeManager.current
            ParcoursesTheme {
                ListsScreen(
                    state = ListsUiState(lists = lists, isLoaded = true),
                    onOpen = { opened += it },
                    onCreate = {},
                    onRename = { id, _ -> renamed += id },
                    onDelete = { deleted += it },
                    onDismissError = {},
                    role = ListsRole.Lists,
                    onLeave = { left += it },
                )
            }
        }
    }

    /** Ligne d'article, par son nom lu par TalkBack (« lait, 2 »). */
    private fun item(name: String) = rule.onNodeWithContentDescription(if (name == "lait") "lait, 2" else name)

    private fun buttons(label: String) = rule.onAllNodesWithTag("$TAG_SWIPE_ACTION.$label").fetchSemanticsNodes().size

    /** Balayage vif vers la gauche, au milieu de la ligne. */
    private fun TouchInjectionScope.swipeToLeft() =
        swipe(Offset(centerX + 40f, centerY), Offset(centerX - 140f, centerY))

    private fun TouchInjectionScope.swipeToRight() =
        swipe(Offset(centerX - 40f, centerY), Offset(centerX + 140f, centerY))

    @Test
    fun noDeleteButtonShowsUntilTheRowIsSwiped() {
        showItems()
        assertEquals(0, buttons("Supprimer"))
        item("lait").performTouchInput { swipeToLeft() }
        rule.waitForIdle()
        assertEquals(1, buttons("Supprimer"))
        // TalkBack lit le bouton une fois : sa description, pas en plus le libellé affiché dessous.
        val button = rule.onNodeWithTag("$TAG_SWIPE_ACTION.Supprimer").fetchSemanticsNode().config
        assertEquals(listOf("Supprimer"), button[SemanticsProperties.ContentDescription])
        assertEquals(null, button.getOrNull(SemanticsProperties.Text))
        assertEquals(emptyList<String>(), deleted)
        rule.onNodeWithTag("$TAG_SWIPE_ACTION.Supprimer").performClick()
        assertEquals(listOf("1"), deleted)
        assertEquals(0, buttons("Supprimer"))
    }

    /** Ligne fermée : un balayage vers la fin de ligne revient au geste retour, il n'ouvre rien. */
    @Test
    fun swipingTowardsTheEndDoesNothingOnAClosedRow() {
        showItems()
        item("lait").performTouchInput { swipeToRight() }
        rule.waitForIdle()
        assertEquals(0, buttons("Supprimer"))
        assertEquals(emptyList<String>(), toggled)
    }

    @Test
    fun rightToLeftSwipesTheOtherWay() {
        showItems(LayoutDirection.Rtl)
        item("lait").performTouchInput { swipeToLeft() }
        rule.waitForIdle()
        assertEquals(0, buttons("Supprimer"))
        item("lait").performTouchInput { swipeToRight() }
        rule.waitForIdle()
        assertEquals(1, buttons("Supprimer"))
    }

    /** Doigt levé tôt et lentement : la ligne revient. Plus loin, elle s'ouvre. Jamais de suppression seule. */
    @Test
    fun aShortSlowSwipeFallsBack() {
        showItems()
        item("lait").performTouchInput { slowDrag(-30f) }
        rule.waitForIdle()
        assertEquals(0, buttons("Supprimer"))
        item("lait").performTouchInput { slowDrag(-90f) }
        rule.waitForIdle()
        assertEquals(1, buttons("Supprimer"))
        assertEquals(emptyList<String>(), deleted)
    }

    /** Geste interrompu par le système (appel, notification) : rien n'est supprimé ni coché, même ligne grande ouverte. */
    @Test
    fun anInterruptedSwipeDeletesNothing() {
        showItems()
        item("lait").performTouchInput {
            down(Offset(centerX + 40f, centerY))
            repeat(10) { moveBy(Offset(-20f, 0f)) }
            cancel()
        }
        rule.waitForIdle()
        assertEquals(emptyList<String>(), deleted)
        assertEquals(emptyList<String>(), toggled)
        item("lait").performTouchInput {
            down(Offset(centerX + 40f, centerY))
            moveBy(Offset(-20f, 0f))
            cancel()
        }
        rule.waitForIdle()
        assertEquals(emptyList<String>(), deleted)
        assertEquals(emptyList<String>(), toggled)
    }

    /** Le bord de l'écran reste au geste retour ; un mouvement vertical reste au défilement. */
    @Test
    fun theScreenEdgeAndScrollingKeepTheirGestures() {
        showItems()
        val width =
            rule
                .onRoot()
                .fetchSemanticsNode()
                .size.width
        val row = item("lait").fetchSemanticsNode().boundsInRoot
        item("lait").performTouchInput {
            // Sur la ligne, mais à moins de 24 dp du bord droit de l'écran.
            val edge = width - 16.dp.toPx() - row.left
            assertTrue(edge < row.width)
            swipe(Offset(edge, centerY), Offset(centerX - 140f, centerY))
        }
        rule.waitForIdle()
        assertEquals(0, buttons("Supprimer"))
        item("lait").performTouchInput { swipe(Offset(centerX, centerY), Offset(centerX - 30f, centerY - 200f)) }
        rule.waitForIdle()
        assertEquals(0, buttons("Supprimer"))
    }

    /** Une zone de geste système plus large que 24 dp (navigation à gestes, réglée plus sensible) reste au système. */
    @Test
    fun aWiderSystemGestureZoneKeepsItsGesture() {
        showItems()
        rule.runOnIdle {
            val zone = (WIDE_GESTURE_ZONE_DP * view.resources.displayMetrics.density).toInt()
            val insets =
                WindowInsets
                    .Builder()
                    .setInsets(WindowInsets.Type.systemGestures(), Insets.of(zone, 0, zone, 0))
                    .build()
            view.dispatchApplyWindowInsets(insets)
        }
        val width =
            rule
                .onRoot()
                .fetchSemanticsNode()
                .size.width
        val row = item("lait").fetchSemanticsNode().boundsInRoot
        item("lait").performTouchInput {
            // Au-delà des 24 dp par défaut, mais dans la zone de 40 dp que déclare le système.
            val inside = width - 32.dp.toPx() - row.left
            swipe(Offset(inside, centerY), Offset(centerX - 140f, centerY))
        }
        rule.waitForIdle()
        assertEquals(0, buttons("Supprimer"))
        // Témoin : le même geste, parti plus loin du bord, ouvre la ligne.
        item("lait").performTouchInput {
            val outside = width - 56.dp.toPx() - row.left
            swipe(Offset(outside, centerY), Offset(outside - 180.dp.toPx(), centerY))
        }
        rule.waitForIdle()
        assertEquals(1, buttons("Supprimer"))
    }

    /** Une seule ligne ouverte ; toucher une ligne la referme sans cocher. */
    @Test
    fun oneRowOpensAtATimeAndATapClosesIt() {
        showItems()
        item("lait").performTouchInput { swipeToLeft() }
        item("œufs").performTouchInput { swipeToLeft() }
        rule.waitForIdle()
        assertEquals(1, buttons("Supprimer"))
        item("lait").performClick()
        rule.waitForIdle()
        assertEquals(0, buttons("Supprimer"))
        assertEquals(emptyList<String>(), toggled)
        item("lait").performClick()
        assertEquals(listOf("1"), toggled)
    }

    /** Sans balayage : action TalkBack « Supprimer », et touche Suppr sur la ligne qui a le focus. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun deletingWithoutSwipingWorksWithTalkBackAndTheKeyboard() {
        showItems()
        val actions = item("lait").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Supprimer", "Choisir le rayon"), actions.map { it.label })
        rule.runOnUiThread { actions.first().action() }
        assertEquals(listOf("1"), deleted)
        keyboard()
        item("œufs").performSemanticsAction(SemanticsActions.RequestFocus)
        // Retour arrière ne supprime pas, comme sur « Mes listes ».
        item("œufs").performKeyInput { pressKey(Key.Backspace) }
        assertEquals(listOf("1"), deleted)
        item("œufs").performKeyInput { pressKey(Key.Delete) }
        assertEquals(listOf("1", "2"), deleted)
    }

    /** « Mes listes » : le balayage révèle les actions permises par mon rôle, comme le balayage natif d'iOS. */
    @Test
    fun aListRowRevealsTheActionsOfMyRole() {
        showLists()
        assertEquals(0, rule.onAllNodesWithContentDescription("Actions pour Semaine").fetchSemanticsNodes().size)
        listRow("a").performTouchInput { swipeToLeft() }
        rule.waitForIdle()
        assertEquals(listOf(1, 1, 0), listOf("Supprimer", "Renommer", "Quitter la liste").map(::buttons))
        rule.onNodeWithTag("$TAG_SWIPE_ACTION.Supprimer").performClick()
        assertEquals(listOf("a"), deleted)

        listRow("v").performTouchInput { swipeToLeft() }
        rule.waitForIdle()
        assertEquals(listOf(0, 0, 1), listOf("Supprimer", "Renommer", "Quitter la liste").map(::buttons))
        rule.onNodeWithTag("$TAG_SWIPE_ACTION.Quitter la liste").performClick()
        // Comme depuis le menu : la confirmation d'abord.
        rule.onNodeWithText("Quitter «\u00a0De Léa\u00a0»\u202f?").assertExists()
        assertEquals(emptyList<String>(), opened)
    }

    private fun listRow(id: String): SemanticsNodeInteraction =
        rule.onNodeWithTag("$TAG_LIST_ROW.$id", useUnmergedTree = true)

    /** Clavier branché : les lignes peuvent prendre le focus. */
    private fun keyboard() {
        rule.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
    }

    /**
     * Balayage complet : l'action lancée est celle de la dernière composition, pas celle de la première (relecture de
     * #280 : l'action est tenue par `rememberUpdatedState`, sans écriture pendant la composition).
     */
    @Test
    fun aFullSwipeRunsTheLatestAction() {
        val performed = mutableListOf<Int>()
        var version by mutableIntStateOf(1)
        rule.setContent {
            ParcoursesTheme {
                val lanes = rememberSwipeLanes()
                val current = version
                val action =
                    SwipeAction(
                        "Pas trouvé",
                        Icons.Default.Check,
                        Color.Red,
                        Color.White,
                        { performed += current },
                        true,
                    )
                SwipeLane("row", lanes, listOf(action), Modifier.testTag("lane")) {
                    Text("Lait", Modifier.fillMaxWidth().height(56.dp))
                }
            }
        }
        version = 2
        rule.waitForIdle()
        rule.onNodeWithTag("lane").performTouchInput { slowDrag(-width * 0.8f) }
        rule.waitForIdle()
        assertEquals(listOf(2), performed)
    }

    /** Glisser lent : le doigt s'arrête avant de se lever, la vitesse ne décide pas. */
    private fun TouchInjectionScope.slowDrag(distance: Float) {
        down(Offset(centerX + 40f, centerY))
        moveBy(Offset(-12f, 0f))
        val steps = 6
        repeat(steps) { moveBy(Offset(distance / steps, 0f), delayMillis = 50) }
        advanceEventTime(200)
        up()
    }

    private companion object {
        const val WIDE_GESTURE_ZONE_DP = 40
    }
}
