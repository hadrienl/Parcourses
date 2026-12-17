package fr.parcourses.app

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.toSize
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.AccessibilityPreferences
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.feature.shopping.RouteKnowledge
import fr.parcourses.feature.shopping.ShoppingSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Mouvements entre écrans : glissements comme sur iOS, sans fondu, et une barre d'onglets qui ne bouge pas. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w360dp-h740dp-xxhdpi")
class TabsDisplayTest {
    @get:Rule
    val rule = createComposeRule()

    private val lists = mutableStateListOf<NavKey>(Route.Lists)
    private val navigation =
        AppNavigation(
            mutableStateOf(AppTab.Lists),
            mutableStateOf(null),
            mapOf(
                AppTab.Today to mutableStateListOf<NavKey>(Route.Today),
                AppTab.Menus to mutableStateListOf<NavKey>(Route.Menus("2026-12-14")),
                AppTab.Recipes to mutableStateListOf<NavKey>(Route.Recipes()),
                AppTab.Lists to lists,
            ),
            mutableStateListOf(),
        )
    private val list = Route.ListDetail("a")

    private var hidden = 0
    private val keyboard =
        object : SoftwareKeyboardController {
            override fun show() = Unit

            override fun hide() {
                hidden++
            }
        }

    private fun show(
        direction: LayoutDirection = LayoutDirection.Ltr,
        reducedMotion: Boolean = false,
    ) {
        rule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides direction,
                LocalSoftwareKeyboardController provides keyboard,
            ) {
                ParcoursesTheme(accessibility = AccessibilityPreferences(reducedMotion = reducedMotion)) {
                    TabsDisplay(navigation, invitations = 0, onBack = navigation::back) { key ->
                        NavEntry(key) { Box(Modifier.fillMaxSize().testTag(key.tag)) }
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
    }

    private val NavKey.tag get() = this::class.simpleName.orEmpty()

    private fun isShown(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    /** Position réelle, sans découpe au bord de l'écran. */
    private fun bounds(tag: String): Rect =
        rule.onNodeWithTag(tag).fetchSemanticsNode().let { Rect(it.positionInRoot, it.size.toSize()) }

    /** Horloge arrêtée : le changement est transmis à la main, puis l'écran qui arrive est composé. */
    private fun navigate(action: () -> Unit) {
        rule.runOnUiThread {
            action()
            Snapshot.sendApplyNotifications()
        }
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
    }

    private fun halfway() = rule.mainClock.advanceTimeBy(100)

    private fun settle() = rule.mainClock.advanceTimeBy(1_000)

    /** La liste arrive de la droite, « Mes listes » recule un peu ; retour : l'inverse. La barre reste à sa place. */
    @Test
    fun aPushedScreenSlidesOverAStillTabBar() {
        show()
        val bar = bounds(TAG_ROOT_TABS)
        val width = bounds("Lists").width
        navigate { lists.add(list) }
        halfway()
        assertTrue(bounds("ListDetail").left in 1f..width - 1)
        assertTrue(bounds("Lists").left in -width / 4..-1f)
        assertEquals(bar, bounds(TAG_ROOT_TABS))
        settle()
        assertEquals(0f, bounds("ListDetail").left)
        assertFalse(isShown("Lists"))

        navigate { navigation.back() }
        halfway()
        assertTrue(bounds("ListDetail").left in 1f..width - 1)
        assertTrue(bounds("Lists").left in -width / 4..-1f)
        assertEquals(bar, bounds(TAG_ROOT_TABS))
        settle()
        assertEquals(0f, bounds("Lists").left)
        assertFalse(isShown("ListDetail"))
    }

    @Test
    fun rightToLeftReversesThePush() {
        show(LayoutDirection.Rtl)
        navigate { lists.add(list) }
        halfway()
        assertTrue(bounds("ListDetail").left < 0)
        assertTrue(bounds("Lists").left > 0)
    }

    /** Feuille ou plein écran sur iOS : il monte du bas, et recouvre l'écran et la barre, restés en place. */
    @Test
    fun aCoverRisesOverTheTabs() {
        show()
        for (cover in listOf(Route.Account, Route.SignIn(), Route.ShareList("a"), Route.Shopping("a", null))) {
            val bar = bounds(TAG_ROOT_TABS)
            val under = bounds("Lists")
            val stack = if (cover is Route.ShareList || cover is Route.Shopping) lists else navigation.overlay
            navigate { stack.add(cover) }
            halfway()
            assertTrue("$cover", bounds(cover.tag).top in 1f..under.height - 1)
            assertEquals(0f, bounds(cover.tag).left)
            assertEquals(under, bounds("Lists"))
            assertEquals(bar, bounds(TAG_ROOT_TABS))
            settle()
            assertEquals(0f, bounds(cover.tag).top)
            assertFalse(isShown(TAG_ROOT_TABS))

            navigate { navigation.back() }
            halfway()
            assertTrue("$cover", bounds(cover.tag).top in 1f..under.height - 1)
            assertEquals(under, bounds("Lists"))
            assertEquals(bar, bounds(TAG_ROOT_TABS))
            settle()
            assertFalse(isShown(cover.tag))
        }
    }

    /** Le bilan remplace le mode courses sur place : le plein écran ne remonte pas une seconde fois. */
    @Test
    fun theSummaryTakesThePlaceOfShopping() {
        lists += listOf(list, Route.Shopping("a", null))
        show()
        val summary = ShoppingSummary(1, 2, storeName = null, knowledge = RouteKnowledge.NoStore)
        navigate { lists[2] = Route.ShoppingSummary("a", summary) }
        assertEquals(0f, bounds("ShoppingSummary").top)
        settle()
        navigate { lists.removeAt(2) }
        halfway()
        assertTrue(bounds("ShoppingSummary").top > 0)
        assertEquals(0f, bounds("ListDetail").left)
    }

    @Test
    fun changingTabsReplacesTheScreenInPlace() {
        show()
        val bar = bounds(TAG_ROOT_TABS)
        navigate { navigation.select(AppTab.Menus) }
        assertEquals(0f, bounds("Menus").left)
        assertEquals(bar, bounds(TAG_ROOT_TABS))
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        assertFalse(isShown("Lists"))
    }

    @Test
    fun reducedMotionReplacesScreensAtOnce() {
        show(reducedMotion = true)
        navigate { lists.add(list) }
        assertEquals(0f, bounds("ListDetail").left)
        navigate { navigation.overlay.add(Route.Account) }
        assertEquals(0f, bounds("Account").top)
    }

    /** Le clavier d'une feuille part dès qu'elle redescend ; il n'est pas fermé quand elle s'ouvre. */
    @Test
    fun theKeyboardLeavesWithItsScreen() {
        show()
        navigate { navigation.overlay.add(Route.SignIn()) }
        settle()
        assertEquals(0, hidden)
        navigate { navigation.back() }
        assertEquals(1, hidden)
        assertTrue(isShown("SignIn"))
    }
}
