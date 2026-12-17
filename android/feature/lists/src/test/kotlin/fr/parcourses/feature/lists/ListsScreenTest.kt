package fr.parcourses.feature.lists

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.account.AccountEntry
import fr.parcourses.core.data.repository.ListSummary
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuRecipe
import fr.parcourses.core.model.RecipeTimes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDateTime

@RunWith(AndroidJUnit4::class)
class ListsScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val opened = mutableListOf<String>()
    private val created = mutableListOf<String>()
    private val renamed = mutableListOf<Pair<String, String>>()
    private val deleted = mutableListOf<String>()
    private var dismissed = 0

    private fun show(
        state: ListsUiState,
        onAbout: (() -> Unit)? = null,
        aboutNeedsAttention: Boolean = false,
        home: HomeUi = HomeUi(now = evening),
        role: ListsRole = ListsRole.Today,
        fontScale: Float = 1f,
    ) {
        rule.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                ParcoursesTheme {
                    ListsScreen(
                        state = state,
                        onOpen = { opened += it },
                        onCreate = { created += it },
                        onRename = { id, name -> renamed += id to name },
                        onDelete = { deleted += it },
                        onDismissError = { dismissed++ },
                        role = role,
                        chrome = RootChrome(onAbout = onAbout, aboutNeedsAttention = aboutNeedsAttention),
                        home = home,
                    )
                }
            }
        }
    }

    /** L'accueil place son en-tête et ses cartes au-dessus des listes (#226) : défilement jusqu'au nœud. */
    private fun scrollTo(matcher: SemanticsMatcher) = rule.onNodeWithTag(TAG_LISTS).performScrollToNode(matcher)

    /** Mercredi 9 décembre 2026, 19 h. */
    private val evening = LocalDateTime.of(2026, 12, 9, 19, 0)
    private val cooked = mutableListOf<String>()
    private val days = mutableListOf<String>()
    private var menusOpened = 0

    private fun menus(vararg entries: MenuEntry) =
        HomeUi(
            now = evening,
            menus =
                HomeMenusUi(
                    entries = entries.toList(),
                    calendarId = "cal",
                    onCook = { cooked += it.id },
                    onMenus = { menusOpened++ },
                    onDay = { days += it },
                ),
        )

    private fun dish(
        id: String,
        date: String,
        name: String,
        ready: Boolean = false,
    ) = MenuEntry(id, "cal", date, 0, 4.0, MenuRecipe(name, listOf("Courgettes")), ready = ready)

    private val lists =
        listOf(
            ListSummary("a", "Semaine", remaining = 2, total = 3),
            ListSummary("b", "Week-end", remaining = 0, total = 4),
            ListSummary("c", "Vide", remaining = 0, total = 0),
            ListSummary("d", "Un seul", remaining = 1, total = 1),
        )

    /** Onglet Listes (#212) : le répertoire sous son titre, sans en-tête du jour, menus ni courses en cours. */
    @Test
    fun theListsTabShowsTheDirectoryAlone() {
        show(
            ListsUiState(lists, isLoaded = true),
            home = menus(dish("e1", "2026-12-09", "Curry")),
            role = ListsRole.Lists,
        )
        rule.onNodeWithText("Mes listes").assertIsDisplayed()
        rule.onNodeWithText("Curry").assertDoesNotExist()
        rule.onNodeWithText("Courses en cours").assertDoesNotExist()
        rule.onNodeWithText("Semaine").performClick()
        assertEquals(listOf("a"), opened)
        rule.onNodeWithTag(TAG_NEW_LIST).assertIsDisplayed()
    }

    @Test
    fun nothingIsShownBeforeTheFirstRead() {
        show(ListsUiState(isLoaded = false))
        rule.onNodeWithText("Aucune liste").assertDoesNotExist()
        rule.onNodeWithTag(TAG_NEW_LIST).assertExists()
    }

    @Test
    fun theEmptyStateInvitesToCreateAList() {
        show(ListsUiState(isLoaded = true))
        rule.onNodeWithText("Aucune liste").assertExists()
        rule.onNodeWithText("Créez votre première liste de courses.").assertExists()
    }

    @Test
    fun eachListShowsItsNameAndItsRemainingCount() {
        show(ListsUiState(lists = lists, isLoaded = true))
        for (text in listOf("Semaine", "2 articles restants", "Tout est coché", "Aucun article", "1 article restant")) {
            scrollTo(hasText(text))
            rule.onNodeWithText(text).assertExists()
        }
    }

    @Test
    fun tappingAListOpensIt() {
        show(ListsUiState(lists = lists, isLoaded = true))
        scrollTo(hasText("Week-end"))
        rule.onNodeWithText("Week-end").performClick()
        assertEquals(listOf("b"), opened)
    }

    @Test
    fun creatingAListNeedsANameAndTrimsNothingItself() {
        show(ListsUiState(isLoaded = true))
        rule.onNodeWithTag(TAG_NEW_LIST).performClick()
        rule.onNodeWithTag(TAG_CONFIRM_NAME).assertIsNotEnabled()
        rule.onNodeWithTag(TAG_NAME_FIELD).performTextInput("Courses")
        rule.onNodeWithTag(TAG_CONFIRM_NAME).assertIsEnabled().performClick()
        assertEquals(listOf("Courses"), created)
        rule.onNodeWithTag(TAG_NAME_FIELD).assertDoesNotExist()
    }

    @Test
    fun renamingStartsFromTheCurrentName() {
        show(ListsUiState(lists = lists, isLoaded = true))
        scrollTo(hasContentDescription("Actions pour Semaine"))
        rule.onNodeWithContentDescription("Actions pour Semaine").performClick()
        rule.onNodeWithText("Renommer").performClick()
        rule.onNodeWithText("Renommer la liste").assertExists()
        rule.onNodeWithTag(TAG_NAME_FIELD).assertTextContains("Semaine")
        rule.onNodeWithTag(TAG_NAME_FIELD).performTextInput(" 2")
        rule.onNodeWithTag(TAG_CONFIRM_NAME).performClick()
        assertEquals(listOf("a" to "Semaine 2"), renamed)
    }

    /** #213 : « Supprimer » supprime tout de suite, sans confirmation, une liste à soi seul comme une liste partagée. */
    @Test
    fun deletingIsImmediate() {
        val shared = ListSummary("f", "Famille", remaining = 1, total = 1, sharedWith = listOf("Léa"))
        show(ListsUiState(lists = lists.take(2) + shared, isLoaded = true))
        scrollTo(hasContentDescription("Actions pour Week-end"))
        rule.onNodeWithContentDescription("Actions pour Week-end").performClick()
        rule.onNodeWithText("Supprimer").performClick()
        assertEquals(listOf("b"), deleted)
        rule.onNodeWithText("Supprimer cette liste et ses articles ?").assertDoesNotExist()

        scrollTo(hasContentDescription("Actions pour Famille"))
        rule.onNodeWithContentDescription("Actions pour Famille").performClick()
        rule.onNodeWithText("Supprimer").performClick()
        assertEquals(listOf("b", "f"), deleted)
        rule.onNodeWithText("Supprimer « Famille » ?").assertDoesNotExist()
    }

    @Test
    fun anErrorIsShownThenAcknowledged() {
        show(ListsUiState(lists = lists, isLoaded = true, errorDetail = "Cet élément n'existe plus."))
        rule.onNodeWithText("L'opération a échoué : Cet élément n'existe plus.").assertExists()
        rule.onNodeWithText("OK").performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun aDialogOnAListThatChangedIdentifierCloses() {
        var state by androidx.compose.runtime.mutableStateOf(ListsUiState(lists = lists, isLoaded = true))
        rule.setContent {
            ParcoursesTheme {
                ListsScreen(state, {}, {}, { id, name -> renamed += id to name }, { deleted += it }, {})
            }
        }
        scrollTo(hasContentDescription("Actions pour Week-end"))
        rule.onNodeWithContentDescription("Actions pour Week-end").performClick()
        rule.onNodeWithText("Renommer").performClick()
        rule.onNodeWithText("Renommer la liste").assertExists()
        // Reprise de compte : la liste revient sous un autre identifiant.
        state = ListsUiState(lists = lists.map { if (it.id == "b") it.copy(id = "b2") else it }, isLoaded = true)
        rule.waitForIdle()
        rule.onNodeWithText("Renommer la liste").assertDoesNotExist()
        assertEquals(emptyList<Pair<String, String>>(), renamed)
    }

    @Test
    fun aboutCarriesABadgeOnlyWhenItNeedsAttention() {
        var needsAttention by mutableStateOf(false)
        rule.setContent {
            ParcoursesTheme {
                ListsScreen(
                    state = ListsUiState(isLoaded = true),
                    onOpen = {},
                    onCreate = {},
                    onRename = { _, _ -> },
                    onDelete = {},
                    onDismissError = {},
                    chrome = RootChrome(onAbout = {}, aboutNeedsAttention = needsAttention),
                )
            }
        }
        rule.onNodeWithTag(TAG_ABOUT_BADGE, useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("À propos").assertExists()
        needsAttention = true
        rule.onNodeWithTag(TAG_ABOUT_BADGE, useUnmergedTree = true).assertExists()
        rule.onNodeWithContentDescription("À propos, action requise").assertExists()
    }

    @Test
    fun anAnonymousAccountOffersToSignInAndALostSessionAsksToReconnect() {
        var account by mutableStateOf(ListsAccountUi())
        var signIns = 0
        var anonymous = 0
        rule.setContent {
            ParcoursesTheme {
                ListsScreen(
                    state = ListsUiState(isLoaded = true),
                    onOpen = {},
                    onCreate = {},
                    onRename = { _, _ -> },
                    onDelete = {},
                    onDismissError = {},
                    chrome = RootChrome(account, onAbout = {}),
                )
            }
        }
        // Sans serveur : pas de bouton compte.
        rule.onNodeWithTag(TAG_SIGN_IN).assertDoesNotExist()
        rule.onNodeWithTag(TAG_ACCOUNT).assertDoesNotExist()
        rule.onNodeWithTag(TAG_SESSION_BANNER).assertDoesNotExist()

        // Comme sur iOS, la connexion est dans la barre supérieure (#161).
        account = ListsAccountUi(entry = AccountEntry.SignIn, onSignIn = { signIns++ })
        rule.onNodeWithTag(TAG_SIGN_IN).performClick()
        assertEquals(1, signIns)

        // Compte e-mail sans session : bandeau, reconnexion, ou compte anonyme après confirmation.
        account =
            ListsAccountUi(
                entry = AccountEntry.Account("H"),
                displayName = "Hadrien",
                needsSignIn = true,
                onSignIn = { signIns++ },
                onContinueWithoutAccount = { anonymous++ },
            )
        rule.onNodeWithTag(TAG_SIGN_IN).assertDoesNotExist()
        // La pastille reste, et dit que la session est perdue.
        rule.onNodeWithContentDescription("Compte, Hadrien. Reconnectez-vous pour synchroniser").assertExists()
        rule.onNodeWithText("Reconnectez-vous pour synchroniser.").assertExists()
        rule.onNodeWithTag(TAG_SESSION_RECONNECT).performClick()
        assertEquals(2, signIns)
        rule.onNodeWithTag(TAG_SESSION_ANONYMOUS).performClick()
        rule.onNodeWithText("Continuer sans compte ?").assertExists()
        assertEquals(0, anonymous)
        rule.onNodeWithTag(TAG_ANONYMOUS_CONFIRM).performClick()
        assertEquals(1, anonymous)
        rule.onNodeWithText("Continuer sans compte ?").assertDoesNotExist()
    }

    private fun showAccount(account: () -> ListsAccountUi) {
        rule.setContent {
            ParcoursesTheme {
                ListsScreen(
                    state = ListsUiState(isLoaded = true),
                    onOpen = {},
                    onCreate = {},
                    onRename = { _, _ -> },
                    onDelete = {},
                    onDismissError = {},
                    chrome = RootChrome(account(), onAbout = {}),
                )
            }
        }
    }

    @Test
    fun aSignedInAccountKeepsAnAccountButtonThatOpensTheAccountScreen() {
        var accounts = 0
        var signIns = 0
        showAccount {
            ListsAccountUi(
                entry = AccountEntry.Account("H"),
                displayName = "Hadrien",
                onSignIn = { signIns++ },
                onAccount = { accounts++ },
            )
        }
        rule.onNodeWithTag(TAG_SIGN_IN).assertDoesNotExist()
        rule.onNodeWithTag(TAG_ACCOUNT_INITIAL, useUnmergedTree = true).assertExists()
        rule
            .onNodeWithTag(TAG_ACCOUNT)
            .assert(hasContentDescription("Compte, Hadrien"))
            .assertHasClickAction()
            // « Appuyez deux fois pour ouvrir votre compte » (iOS : indication « Ouvre votre compte »).
            .assert(
                SemanticsMatcher("ouvre le compte") {
                    it.config.getOrNull(SemanticsActions.OnClick)?.label == "ouvrir votre compte"
                },
            ).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertIsEnabled()
            .assertTouchHeightIsEqualTo(48.dp)
            .assertTouchWidthIsEqualTo(48.dp)
            .performClick()
        assertEquals(1, accounts)
        assertEquals(0, signIns)
        // Un compte e-mail n'est pas invité à se connecter sous les listes.
        rule.onNodeWithText("Se connecter").assertDoesNotExist()
    }

    @Test
    fun withoutAFirstNameTheAccountButtonShowsAPerson() {
        showAccount { ListsAccountUi(entry = AccountEntry.Account(null), displayName = " ") }
        rule.onNodeWithTag(TAG_ACCOUNT_INITIAL, useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag(TAG_ACCOUNT).assert(hasContentDescription("Compte"))
    }

    @Test
    fun theAccountButtonStaysVisibleButDisabledDuringAnUnfinishedSignOut() {
        var account by mutableStateOf(ListsAccountUi(entry = AccountEntry.Account("H"), entryEnabled = false))
        showAccount { account }
        rule.onNodeWithTag(TAG_ACCOUNT).assertIsNotEnabled()

        // Compte redevenu anonyme, purge pas finie : « Se connecter » reste visible, désactivé.
        account = ListsAccountUi(entry = AccountEntry.SignIn, entryEnabled = false)
        rule.onNodeWithTag(TAG_SIGN_IN).assertIsNotEnabled()
        rule.onNodeWithTag(TAG_SIGN_IN).assertHeightIsAtLeast(48.dp)
    }

    // region Accueil (#202, Android #226)

    @Test
    fun theHomeOpensOnTodaysDate() {
        show(ListsUiState(isLoaded = true))
        rule.onNodeWithText("Bonsoir").assertExists()
        rule.onNodeWithTag(TAG_HOME_DATE).assertTextEquals("Mercredi 9 décembre")
        // Sans calendrier, l'accueil commence aux courses : ni « Aujourd'hui », ni semaine.
        rule.onNodeWithTag(TAG_TONIGHT_FREE).assertDoesNotExist()
        rule.onNodeWithTag(TAG_WEEK_STRIP).assertDoesNotExist()
    }

    @Test
    fun todaysDishIsCookedFromTheHome() {
        show(ListsUiState(isLoaded = true), home = menus(dish("g", "2026-12-09", "Gratin", ready = true)))
        rule.onNodeWithText("Gratin").assertExists()
        rule.onNodeWithText("Prêt à cuisiner").assertExists()
        rule.onNodeWithTag(TAG_TONIGHT_COOK).performClick()
        assertEquals(listOf("g"), cooked)
        rule.onNodeWithTag(TAG_TONIGHT_TOMORROW).performClick()
        assertEquals(listOf("2026-12-10"), days)
    }

    @Test
    fun aDishToStartTodayOpensItsRecipe() {
        val marinade =
            dish("m", "2026-12-10", "Bœuf mariné").let {
                it.copy(recipe = it.recipe.copy(times = RecipeTimes.of("PT20M", "PT15M", "PT12H35M")))
            }
        show(ListsUiState(isLoaded = true), home = menus(marinade))
        rule.onNodeWithText("Pour demain : Bœuf mariné, à lancer ce soir").performClick()
        assertEquals(listOf("m"), cooked)
    }

    /** « Mes listes » est une seule carte : ses lignes se touchent (#239). */
    @Test
    @Config(qualifiers = "w411dp-h1600dp")
    fun listRowsTouchEachOther() {
        show(ListsUiState(lists = lists, isLoaded = true))
        val rows = lists.map { rule.onNodeWithTag("$TAG_LIST_ROW.${it.id}").getUnclippedBoundsInRoot() }
        rows.zipWithNext { above, below -> assertEquals(above.bottom.value, below.top.value, 0.5f) }
    }

    /** Petit écran, police à 140 % : les boutons s'empilent plutôt que de couper un mot. */
    @Test
    // Vraies mesures de texte : sans ce mode, chaque caractère fait 1 px et tout tient.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w280dp-h1600dp")
    fun buttonsStackWhenTheyDoNotFit() {
        show(ListsUiState(isLoaded = true), home = menus(dish("g", "2026-12-09", "Gratin")), fontScale = 1.4f)
        val cook = rule.onNodeWithTag(TAG_TONIGHT_COOK).getUnclippedBoundsInRoot()
        val tomorrow = rule.onNodeWithTag(TAG_TONIGHT_TOMORROW).getUnclippedBoundsInRoot()
        assertTrue("$cook puis $tomorrow", tomorrow.top >= cook.bottom)
    }

    @Test
    @Config(qualifiers = "w360dp-h1600dp")
    fun weekDaysAreFullTouchTargets() {
        show(ListsUiState(isLoaded = true), home = menus(dish("g", "2026-12-09", "Gratin")))
        rule.onNodeWithTag("$TAG_WEEK_DAY.2026-12-09").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun aFreeDayOffersTheMenus() {
        show(ListsUiState(isLoaded = true), home = menus(dish("c", "2026-12-12", "Curry")))
        rule.onNodeWithText("Rien de prévu aujourd'hui").assertExists()
        rule.onNodeWithText("Voir les menus").performClick()
        rule.onNodeWithTag(TAG_HOME_MENUS).performClick()
        assertEquals(2, menusOpened)
    }

    @Test
    fun aDayOfTheWeekOpensThatDay() {
        show(ListsUiState(isLoaded = true), home = menus(dish("c", "2026-12-12", "Curry")))
        scrollTo(hasTestTag(TAG_WEEK_STRIP))
        rule.onNodeWithContentDescription("samedi 12 décembre, Curry").assertExists()
        rule.onNodeWithContentDescription("mercredi 9 décembre, aujourd'hui, aucun plat").assertExists()
        rule.onNodeWithTag("$TAG_WEEK_DAY.2026-12-12").performClick()
        assertEquals(listOf("2026-12-12"), days)
    }

    @Test
    fun theCurrentShoppingCardOpensItsList() {
        val started =
            ListSummary("s", "Marché", remaining = 2, total = 3, upcoming = listOf("Poireaux", "Carottes"))
        show(ListsUiState(lists = listOf(started), isLoaded = true))
        rule
            .onNodeWithContentDescription(
                "Courses en cours, Marché, 1 sur 3 articles cochés, à prendre : Poireaux, Carottes",
            ).assertExists()
        rule.onNodeWithTag(TAG_CURRENT_SHOPPING).performClick()
        assertEquals(listOf("s"), opened)
    }

    // endregion
}

/** Géométrie compacte séparée des dialogues, vérifiés par ListsScreenTest. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h640dp")
class CompactListsScreenTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun compactHomeKeepsSignInAndFullWidthCreationSeparateAndActionable() {
        var signIns = 0
        var account by mutableStateOf(ListsAccountUi(entry = AccountEntry.SignIn, onSignIn = { signIns++ }))
        rule.setContent {
            ParcoursesTheme {
                ListsScreen(
                    state = ListsUiState(isLoaded = true),
                    onOpen = {},
                    onCreate = {},
                    onRename = { _, _ -> },
                    onDelete = {},
                    onDismissError = {},
                    chrome = RootChrome(account),
                )
            }
        }
        val signIn =
            rule
                .onNodeWithTag(TAG_SIGN_IN)
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot
        val create =
            rule
                .onNodeWithTag(TAG_NEW_LIST)
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot
        assertTrue(signIn.bottom <= create.top)
        assertTrue(create.width >= with(rule.density) { 328.dp.toPx() })
        rule.onAllNodesWithText("Se connecter").assertCountEquals(1)
        rule.onNodeWithTag(TAG_SIGN_IN).performClick()
        assertEquals(1, signIns)
        rule.onNodeWithTag(TAG_NEW_LIST).assertHasClickAction()

        account = ListsAccountUi(entry = AccountEntry.Account("H"))
        rule.onNodeWithTag(TAG_SIGN_IN).assertDoesNotExist()
        rule.onNodeWithTag(TAG_ACCOUNT).assertIsDisplayed()
        rule.onNodeWithText("Créez votre première liste de courses.").assertIsDisplayed()
        rule.onNodeWithTag(TAG_NEW_LIST).assertIsDisplayed()
    }
}
