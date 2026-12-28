package fr.parcourses.feature.lists

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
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
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeUp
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
        home: HomeUi = HomeUi(now = evening),
        role: ListsRole = ListsRole.Today,
        fontScale: Float = 1f,
    ) = show(state, { home }, role, fontScale)

    /** [home] est relu à chaque changement d'état : l'accueil suit ses données. */
    private fun show(
        state: ListsUiState,
        home: () -> HomeUi,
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
                        home = home(),
                    )
                }
            }
        }
    }

    /** L'accueil place son en-tête et ses cartes au-dessus des listes (#226) : défilement jusqu'au nœud. */
    private fun scrollTo(matcher: SemanticsMatcher) = rule.onNodeWithTag(TAG_LISTS).performScrollToNode(matcher)

    /** Appui long sur une ligne : le menu de ses actions, comme le menu contextuel d'iOS. */
    private fun openMenu(id: String) =
        rule.onNodeWithTag("$TAG_LIST_ROW.$id", useUnmergedTree = true).performTouchInput { longClick() }

    /** Dégage le bas de la liste du bouton fixe, sous lequel elle défile : un nœud « visible » peut y être caché. */
    private fun clearOfTheButton() {
        rule.onNodeWithTag(TAG_LISTS).performTouchInput { swipeUp(startY = centerY, endY = centerY - 150.dp.toPx()) }
        rule.waitForIdle()
    }

    /** Mercredi 9 décembre 2026, 19 h. */
    private val evening = LocalDateTime.of(2026, 12, 9, 19, 0)
    private val cooked = mutableListOf<String>()
    private val days = mutableListOf<String>()
    private var menusOpened = 0

    private fun menus(
        vararg entries: MenuEntry,
        cooked: Set<String> = emptySet(),
    ) = HomeUi(
            now = evening,
            menus =
                HomeMenusUi(
                    entries = entries.toList(),
                    calendarId = "cal",
                    cooked = cooked,
                    onCook = { this.cooked += it.id },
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
        scrollTo(hasTestTag("$TAG_LIST_ROW.a"))
        clearOfTheButton()
        openMenu("a")
        rule.onNodeWithText("Renommer").performClick()
        rule.onNodeWithText("Renommer la liste").assertExists()
        rule.onNodeWithTag(TAG_NAME_FIELD).assertTextContains("Semaine")
        rule.onNodeWithTag(TAG_NAME_FIELD).performTextInput(" 2")
        rule.onNodeWithTag(TAG_CONFIRM_NAME).performClick()
        assertEquals(listOf("a" to "Semaine 2"), renamed)
    }

    /**
     * Sans balayage : TalkBack propose les actions de la ligne et nomme l'appui long ; au clavier, Suppr supprime (pas le
     * retour arrière) et Menu ouvre le menu.
     */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun listActionsWorkWithoutSwiping() {
        var mode: InputModeManager? = null
        rule.setContent {
            mode = LocalInputModeManager.current
            ParcoursesTheme {
                ListsScreen(ListsUiState(lists = lists, isLoaded = true), {}, {}, { _, _ -> }, { deleted += it }, {})
            }
        }
        val semaine = rule.onNodeWithText("Semaine")
        val actions = semaine.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Supprimer", "Renommer"), actions.map { it.label })
        // L'appui long annonce ce qu'il fait.
        assertEquals("Afficher les actions", semaine.fetchSemanticsNode().config[SemanticsActions.OnLongClick].label)
        rule.runOnIdle { mode?.requestInputMode(InputMode.Keyboard) }
        semaine.performSemanticsAction(SemanticsActions.RequestFocus)
        // Retour arrière ne supprime pas : une frappe destinée à un champ emporterait la liste.
        semaine.performKeyInput { pressKey(Key.Backspace) }
        assertEquals(emptyList<String>(), deleted)
        semaine.performKeyInput { pressKey(Key.Delete) }
        assertEquals(listOf("a"), deleted)
        rule.onNodeWithText("Renommer").assertDoesNotExist()
        semaine.performKeyInput { pressKey(Key.Menu) }
        rule.onNodeWithText("Renommer").assertExists()
    }

    /** #213 : « Supprimer » supprime tout de suite, sans confirmation, une liste à soi seul comme une liste partagée. */
    @Test
    fun deletingIsImmediate() {
        val shared = ListSummary("f", "Famille", remaining = 1, total = 1, sharedWith = listOf("Léa"))
        show(ListsUiState(lists = lists.take(2) + shared, isLoaded = true))
        scrollTo(hasTestTag("$TAG_LIST_ROW.b"))
        openMenu("b")
        rule.onNodeWithText("Supprimer").performClick()
        assertEquals(listOf("b"), deleted)
        rule.onNodeWithText("Supprimer cette liste et ses articles ?").assertDoesNotExist()

        scrollTo(hasTestTag("$TAG_LIST_ROW.f"))
        openMenu("f")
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
        scrollTo(hasTestTag("$TAG_LIST_ROW.b"))
        openMenu("b")
        rule.onNodeWithText("Renommer").performClick()
        rule.onNodeWithText("Renommer la liste").assertExists()
        // Reprise de compte : la liste revient sous un autre identifiant.
        state = ListsUiState(lists = lists.map { if (it.id == "b") it.copy(id = "b2") else it }, isLoaded = true)
        rule.waitForIdle()
        rule.onNodeWithText("Renommer la liste").assertDoesNotExist()
        assertEquals(emptyList<Pair<String, String>>(), renamed)
    }

    @Test
    fun theBadgeAlwaysOpensTheAccountAndALostSessionAsksToReconnect() {
        var accounts = 0
        var account by mutableStateOf(ListsAccountUi(onAccount = { accounts++ }))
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
                    chrome = RootChrome(account),
                )
            }
        }
        // Sans serveur aussi, la pastille mène à la vue Compte, donc à À propos.
        rule.onNodeWithTag(TAG_ACCOUNT).performClick()
        assertEquals(1, accounts)
        rule.onNodeWithTag(TAG_SESSION_BANNER).assertDoesNotExist()

        // Compte anonyme : la même pastille, où la vue Compte propose la connexion.
        account = ListsAccountUi(entry = AccountEntry.SignIn, onAccount = { accounts++ })
        rule.onNodeWithTag(TAG_ACCOUNT).assert(hasContentDescription("Compte")).performClick()
        assertEquals(2, accounts)

        // Compte e-mail sans session : bandeau, reconnexion, ou compte anonyme après confirmation.
        account =
            ListsAccountUi(
                entry = AccountEntry.Account("H"),
                displayName = "Hadrien",
                needsSignIn = true,
                onSignIn = { signIns++ },
                onContinueWithoutAccount = { anonymous++ },
            )
        // La pastille reste, et dit que la session est perdue.
        rule.onNodeWithContentDescription("Compte, Hadrien. Reconnectez-vous pour synchroniser").assertExists()
        rule.onNodeWithText("Reconnectez-vous pour synchroniser.").assertExists()
        rule.onNodeWithTag(TAG_SESSION_RECONNECT).performClick()
        assertEquals(1, signIns)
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
                    chrome = RootChrome(account()),
                )
            }
        }
    }

    /** Compte suspendu (#336) : dit dans chaque onglet, sans « Se reconnecter », qui échouerait. */
    @Test
    fun aSuspendedAccountIsNotOfferedToReconnect() {
        var anonymous = 0
        showAccount {
            ListsAccountUi(
                entry = AccountEntry.Account("H"),
                displayName = "Hadrien",
                needsSignIn = true,
                suspended = true,
                onContinueWithoutAccount = { anonymous++ },
            )
        }
        rule.onNodeWithContentDescription("Compte, Hadrien, action requise").assertExists()
        rule.onNodeWithText("Ce compte est suspendu : il ne peut pas se connecter pour le moment.").assertExists()
        rule.onNodeWithTag(TAG_SESSION_RECONNECT).assertDoesNotExist()
        rule.onNodeWithTag(TAG_SESSION_ANONYMOUS).performClick()
        rule.onNodeWithTag(TAG_ANONYMOUS_CONFIRM).performClick()
        assertEquals(1, anonymous)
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

    /** Déconnexion inachevée : la pastille reste active, À propos n'est que derrière elle. */
    @Test
    fun theAccountButtonStaysActiveDuringAnUnfinishedSignOut() {
        showAccount { ListsAccountUi(entry = AccountEntry.SignIn, entryEnabled = false) }
        rule.onNodeWithTag(TAG_ACCOUNT).assertIsEnabled().assertTouchHeightIsEqualTo(48.dp)
    }

    /** Aucune liste sans compte : le texte dit de se connecter, le bouton est juste dessous. */
    @Test
    fun theEmptyListsOfferToSignInOnlyWhenTheTextSaysSo() {
        var signIns = 0
        var account by mutableStateOf(ListsAccountUi(entry = AccountEntry.SignIn, onSignIn = { signIns++ }))
        showAccount { account }
        rule.onNodeWithTag(TAG_LISTS_SIGN_IN).assertTextEquals("Se connecter").performClick()
        assertEquals(1, signIns)
        rule.onNodeWithText("Vous avez reçu une invitation", substring = true).assertExists()

        for (other in listOf(
            ListsAccountUi(),
            ListsAccountUi(entry = AccountEntry.SignIn, entryEnabled = false),
            ListsAccountUi(entry = AccountEntry.Account("H"), displayName = "Hadrien"),
        )) {
            account = other
            rule.onNodeWithTag(TAG_LISTS_SIGN_IN).assertDoesNotExist()
            rule.onNodeWithText("Vous avez reçu une invitation", substring = true).assertDoesNotExist()
        }
    }

    /** Session illisible (#51) : un point sur la pastille, lu avec elle, connecté ou non. */
    @Test
    fun theAccountButtonSaysWhenItNeedsAttention() {
        var account by mutableStateOf(ListsAccountUi())
        showAccount { account }
        rule.onNodeWithTag(TAG_ACCOUNT_ATTENTION, useUnmergedTree = true).assertDoesNotExist()
        account = ListsAccountUi(needsAttention = true)
        rule.onNodeWithTag(TAG_ACCOUNT_ATTENTION, useUnmergedTree = true).assertExists()
        rule.onNodeWithTag(TAG_ACCOUNT).assert(hasContentDescription("Compte, action requise"))
        account = ListsAccountUi(AccountEntry.Account("H"), "Hadrien", needsAttention = true)
        rule.onNodeWithTag(TAG_ACCOUNT).assert(hasContentDescription("Compte, Hadrien, action requise"))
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

    /** Point 17 : TalkBack dit ce que font « Cuisiner » et « Demain », comme les indices d'iOS. */
    @Test
    fun theTonightButtonsSayWhatTheyOpen() {
        show(ListsUiState(isLoaded = true), home = menus(dish("g", "2026-12-09", "Gratin", ready = true)))

        fun label(tag: String) =
            rule
                .onNodeWithTag(tag)
                .fetchSemanticsNode()
                .config[SemanticsActions.OnClick]
                .label
        assertEquals("Ouvrir la recette de Gratin", label(TAG_TONIGHT_COOK))
        assertEquals("Ouvrir les plats de demain", label(TAG_TONIGHT_TOMORROW))
        rule.onNodeWithTag(TAG_TONIGHT_COOK).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("g"), cooked)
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

    /** #392 : le plat cuisiné laisse la place au suivant, et revient quand sa marque est retirée. */
    @Test
    fun theCardShowsTheNextDishNotCookedYet() {
        val dishes = arrayOf(dish("c", "2026-12-09", "Curry"), dish("g", "2026-12-09", "Gratin").copy(position = 1))
        var home by mutableStateOf(menus(*dishes, cooked = setOf("c")))
        show(ListsUiState(isLoaded = true), home = { home })
        rule.onNodeWithText("Et aussi : Curry").assertExists()
        rule.onNodeWithTag(TAG_TONIGHT_COOK).performClick()
        assertEquals(listOf("g"), cooked)
        home = menus(*dishes)
        rule.onNodeWithText("Et aussi : Gratin").assertExists()
        // Tout est cuisiné : la carte garde l'ordre du calendrier.
        home = menus(*dishes, cooked = setOf("c", "g"))
        rule.onNodeWithText("Et aussi : Gratin").assertExists()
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
        clearOfTheButton()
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

    /**
     * Point 16 : la carte « Courses en cours » a les actions de sa ligne de « Mes listes », comme sur iOS (#213) :
     * menu à l'appui long, actions TalkBack du balayage.
     */
    @Test
    fun theCurrentShoppingCardHasTheListActions() {
        val started = ListSummary("s", "Marché", remaining = 2, total = 3)
        show(ListsUiState(lists = listOf(started), isLoaded = true))
        val card =
            rule.onNode(hasContentDescription("Courses en cours", substring = true).and(hasClickAction()))
        val actions = card.fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }
        assertEquals(listOf("Supprimer", "Renommer"), actions)
        rule.onNodeWithTag(TAG_CURRENT_SHOPPING, useUnmergedTree = true).performTouchInput { longClick() }
        rule.onNodeWithText("Supprimer").performClick()
        assertEquals(listOf("s"), deleted)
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
    fun compactHomeKeepsTheAccountAndFullWidthCreationSeparateAndActionable() {
        var accounts = 0
        var account by mutableStateOf(ListsAccountUi(entry = AccountEntry.SignIn, onAccount = { accounts++ }))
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
        val badge =
            rule
                .onNodeWithTag(TAG_ACCOUNT)
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot
        val create =
            rule
                .onNodeWithTag(TAG_NEW_LIST)
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot
        assertTrue(badge.bottom <= create.top)
        assertTrue(create.width >= with(rule.density) { 328.dp.toPx() })
        rule.onNodeWithTag(TAG_ACCOUNT).performClick()
        assertEquals(1, accounts)
        rule.onNodeWithTag(TAG_NEW_LIST).assertHasClickAction()

        account = ListsAccountUi(entry = AccountEntry.Account("H"))
        rule.onNodeWithTag(TAG_ACCOUNT).assertIsDisplayed()
        rule.onNodeWithText("Créez votre première liste de courses.").assertIsDisplayed()
        rule.onNodeWithTag(TAG_NEW_LIST).assertIsDisplayed()
    }
}
