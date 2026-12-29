package fr.parcourses.app

import android.app.Application
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import fr.parcourses.core.data.account.AccountEntry
import fr.parcourses.core.data.account.AccountLinkOutcome
import fr.parcourses.core.data.account.AccountLinkPhase
import fr.parcourses.core.data.account.AccountLinkState
import fr.parcourses.core.data.account.AccountState
import fr.parcourses.core.data.repository.ListSummary
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.designsystem.DishPhotos
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuRecipe
import fr.parcourses.core.model.RecipeTimes
import fr.parcourses.core.network.dto.EmailCodePurpose
import fr.parcourses.feature.lists.HomeMenusUi
import fr.parcourses.feature.lists.HomeUi
import fr.parcourses.feature.lists.ItemRow
import fr.parcourses.feature.lists.ItemSection
import fr.parcourses.feature.lists.ListDetailScreen
import fr.parcourses.feature.lists.ListDetailUiState
import fr.parcourses.feature.lists.ListsAccountUi
import fr.parcourses.feature.lists.ListsRole
import fr.parcourses.feature.lists.ListsScreen
import fr.parcourses.feature.lists.ListsUiState
import fr.parcourses.feature.lists.RootChrome
import fr.parcourses.feature.shopping.RouteKnowledge
import fr.parcourses.feature.shopping.ShoppingActions
import fr.parcourses.feature.shopping.ShoppingRow
import fr.parcourses.feature.shopping.ShoppingScreen
import fr.parcourses.feature.shopping.ShoppingSection
import fr.parcourses.feature.shopping.ShoppingSummary
import fr.parcourses.feature.shopping.ShoppingSummaryScreen
import fr.parcourses.feature.shopping.ShoppingUiState
import fr.parcourses.feature.shopping.ShoppingUndo
import fr.parcourses.feature.storepicker.StoreCandidate
import fr.parcourses.feature.storepicker.StorePickerActions
import fr.parcourses.feature.storepicker.StorePickerPhase
import fr.parcourses.feature.storepicker.StorePickerScreen
import fr.parcourses.feature.storepicker.StorePickerUiState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDateTime

/**
 * Captures de référence de la direction B3 (#6) : chaque écran en clair, en sombre et avec la police à 200 %.
 * `./gradlew :app:recordRoborazziDebug` les écrit dans `app/src/test/screenshots/`, `:app:verifyRoborazziDebug` les
 * compare. Lancés par `testDebugUnitTest` sans l'une de ces tâches, les tests composent chaque écran sans rien écrire :
 * une composition qui plante fait échouer la CI.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// Application neutre : celle de l'app ouvre la base (SQLite natif), inutile pour composer un écran.
@Config(qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class ScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    private fun capture(
        name: String,
        dark: Boolean = false,
        fontScale: Float = 1f,
        /** Geste fait avant la capture (balayage d'une ligne). */
        gesture: (() -> Unit)? = null,
        content: @Composable () -> Unit,
    ) {
        // Photos décodées d'avance, comme dans l'app : sinon la capture dépendrait du décodage en arrière-plan.
        val context = ApplicationProvider.getApplicationContext<Application>()
        val dishes = listOf(withMenus, startingToday).flatMap { it.menus?.entries.orEmpty() }
        DishPhotos.prepare(context, Density(context), dishes.map { it.recipe.ingredients })
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                ParcoursesTheme(darkTheme = dark) { content() }
            }
        }
        rule.mainClock.advanceTimeBy(SETTLE_MS)
        gesture?.let {
            it()
            rule.mainClock.advanceTimeBy(SETTLE_MS)
        }
        rule.onRoot().captureRoboImage("src/test/screenshots/$name.png", roborazziOptions = options)
    }

    /** Balayage vif d'une ligne vers le début de ligne : ses actions apparaissent (comme sur iOS). */
    private fun swipeOpen(text: String) {
        rule.onNodeWithText(text).performTouchInput {
            swipe(Offset(centerX + 40f, centerY), Offset(centerX - 140f, centerY), durationMillis = 150)
        }
    }

    // region Données

    private val lists =
        ListsUiState(
            lists =
                listOf(
                    ListSummary(
                        "1",
                        "Courses de la semaine",
                        remaining = 7,
                        total = 9,
                        upcoming = listOf("Tomates", "Basilic", "Pâtes"),
                    ),
                    ListSummary("2", "Apéro samedi", remaining = 0, total = 4),
                    ListSummary("3", "Bricolage", remaining = 0, total = 0),
                ),
            isLoaded = true,
        )

    private fun item(
        id: String,
        label: String,
        quantity: String?,
        category: String,
        checked: Boolean = false,
    ) = ItemRow(id, label, quantity, category, label.lowercase(), checked)

    private val detail =
        ListDetailUiState(
            name = "Courses de la semaine",
            sections =
                listOf(
                    ItemSection(
                        "produce",
                        "Fruits et légumes",
                        listOf(item("1", "Tomates", "6", "produce"), item("2", "Basilic", "1", "produce")),
                    ),
                    ItemSection("bio", "Bio", listOf(item("3", "Quinoa", "500 g", "bio"))),
                    ItemSection(
                        "dairy",
                        "Crèmerie, œufs, ultra-frais",
                        listOf(item("4", "Lait entier", "2", "dairy"), item("5", "Comté", "200 g", "dairy", true)),
                    ),
                    ItemSection("savory-grocery", "Épicerie salée", listOf(item("6", "Pâtes", null, "savory-grocery"))),
                ),
            isLoaded = true,
        )

    private fun row(
        id: String,
        label: String,
        quantity: String?,
        aisle: String,
        checked: Boolean = false,
    ) = ShoppingRow(id, label, quantity, checked, aisle)

    private val tomatoes = row("1", "Tomates", "6", "produce", checked = true)
    private val basil = row("2", "Basilic", "1", "produce")
    private val milk = row("3", "Lait entier", "2", "dairy")
    private val cheese = row("4", "Comté", "200 g", "dairy")
    private val pasta = row("5", "Pâtes", null, "savory-grocery")
    private val coffee = row("6", "Café moulu", "1", "savory-grocery")

    private val learned =
        ShoppingUiState(
            isLoaded = true,
            name = "Courses de la semaine",
            storeName = "Super U · Rennes Cleunay",
            toBuy = listOf(tomatoes, basil, pasta, coffee, milk, cheese),
            basket = listOf(row("7", "Pain", null, "bakery", checked = true)),
            sections =
                listOf(
                    ShoppingSection("produce", "Fruits et légumes", listOf(tomatoes, basil)),
                    ShoppingSection("savory-grocery", "Épicerie salée", listOf(pasta, coffee)),
                    ShoppingSection("dairy", "Crèmerie, œufs, ultra-frais", listOf(milk, cheese)),
                ),
            groupsByAisle = false,
            knowledge = RouteKnowledge.Learned(82),
            undo = ShoppingUndo(ShoppingUndo.Kind.Check, "1", "Tomates", "c1", 0),
        )

    private val unknown =
        learned.copy(
            storeName = "Carrefour City · Colombier",
            toBuy = listOf(basil, milk, cheese, pasta),
            sections =
                listOf(
                    ShoppingSection("produce", "Fruits et légumes", listOf(basil)),
                    ShoppingSection("dairy", "Crèmerie, œufs, ultra-frais", listOf(milk, cheese)),
                    ShoppingSection("savory-grocery", "Épicerie salée", listOf(pasta)),
                ),
            groupsByAisle = true,
            knowledge = RouteKnowledge.Unknown,
            basket = emptyList(),
            notFound = listOf(row("8", "Safran", null, "savory-grocery")),
            undo = null,
        )

    private val picker =
        StorePickerUiState(
            phase =
                StorePickerPhase.Precise(
                    proposed =
                        StoreCandidate(
                            "s1",
                            "Super U · Cleunay",
                            address = "Rue Jules Lallemand",
                            distanceM = 350.0,
                        ),
                    others =
                        listOf(
                            StoreCandidate(
                                "s2",
                                "Carrefour City · Colombier",
                                address = "Place Colombier",
                                distanceM = 900.0,
                            ),
                            StoreCandidate("s3", "Biocoop · Bréquigny", address = "Bd Albert 1er", distanceM = 1400.0),
                        ),
                ),
        )

    private val pickerActions = StorePickerActions({}, {}, {}, {}, {}, {}, {}, {}, {})

    private val summary = ShoppingSummary(12, 18, "Super U · Rennes Cleunay", RouteKnowledge.Learned(82))

    /** Mercredi 9 décembre 2026, 19 h : en-tête fixe, quelle que soit l'heure du test. */
    private val evening = LocalDateTime.of(2026, 12, 9, 19, 0)

    private val noMenus = HomeUi(now = evening)

    private fun dish(
        id: String,
        date: String,
        name: String,
        ingredients: List<String>,
        ready: Boolean = false,
        position: Int = 0,
        times: RecipeTimes = RecipeTimes.of("PT15M", "PT20M", null),
    ) = MenuEntry(id, "cal", date, position, 4.0, MenuRecipe(name, ingredients, times), ready = ready)

    private val withMenus =
        HomeUi(
            now = evening,
            menus =
                HomeMenusUi(
                    entries =
                        listOf(
                            dish("1", "2026-12-07", "Soupe de potiron", listOf("Potiron", "Oignons", "Crème fraîche")),
                            dish(
                                "2",
                                "2026-12-09",
                                "Gratin de courgettes",
                                listOf("Courgettes", "Œufs", "Riz"),
                                ready = true,
                            ),
                            dish("3", "2026-12-09", "Salade verte", listOf("Salade"), position = 1),
                            dish("4", "2026-12-12", "Curry de pois chiches", listOf("Lait de coco")),
                        ),
                    calendarId = "cal",
                    cooked = emptySet(),
                ),
        )

    // endregion

    // region Listes

    @Test
    fun homeLight() =
        capture("home-light") {
            ListsScreen(lists, {}, {}, { _, _ -> }, {}, {}, home = withMenus)
        }

    @Test
    fun homeDark() =
        capture(
            "home-dark",
            dark = true,
        ) { ListsScreen(lists, {}, {}, { _, _ -> }, {}, {}, home = withMenus) }

    @Test
    fun homeLarge() =
        capture(
            "home-200",
            fontScale = 2f,
        ) { ListsScreen(lists, {}, {}, { _, _ -> }, {}, {}, home = withMenus) }

    /** Petit écran (360 dp), police un peu agrandie : les boutons ne coupent aucun mot. */
    @Test
    @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun homeNarrow() =
        capture("home-360", fontScale = 1f) {
            ListsScreen(lists, {}, {}, { _, _ -> }, {}, {}, home = withMenus)
        }

    @Test
    @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun homeNarrowEnlarged() =
        capture("home-360-130", fontScale = 1.3f) {
            ListsScreen(lists, {}, {}, { _, _ -> }, {}, {}, home = withMenus)
        }

    /** Un plat de demain à lancer ce soir (#225) : bandeau en tête, et rien de prévu aujourd'hui. */
    private val startingToday =
        HomeUi(
            now = evening,
            menus =
                HomeMenusUi(
                    entries =
                        listOf(
                            dish(
                                "1",
                                "2026-12-10",
                                "Bœuf mariné",
                                listOf("Bœuf", "Carottes"),
                                times = RecipeTimes.of("PT20M", "PT15M", "PT12H35M"),
                            ),
                        ),
                    calendarId = "cal",
                    cooked = emptySet(),
                ),
        )

    @Composable
    private fun HomeStart() = ListsScreen(lists, {}, {}, { _, _ -> }, {}, {}, home = startingToday)

    @Test
    fun homeStartLight() = capture("home-start-light") { HomeStart() }

    @Test
    fun homeStartDark() = capture("home-start-dark", dark = true) { HomeStart() }

    @Test
    fun homeStartLarge() = capture("home-start-200", fontScale = 2f) { HomeStart() }

    @Test
    fun listsLight() = capture("lists-light") { ListsScreen(lists, {}, {}, { _, _ -> }, {}, {}, home = noMenus) }

    @Test
    fun listsDark() =
        capture("lists-dark", dark = true) { ListsScreen(lists, {}, {}, { _, _ -> }, {}, {}, home = noMenus) }

    @Test
    fun listsLarge() =
        capture("lists-200", fontScale = 2f) {
            ListsScreen(lists, {}, {}, { _, _ -> }, {}, {}, home = noMenus)
        }

    @Composable
    private fun Detail() = ListDetailScreen(detail, TextFieldState(), {}, {}, {}, {}, {}, {}, onStartShopping = {})

    @Test
    fun detailLight() = capture("list-detail-light") { Detail() }

    @Test
    fun detailDark() = capture("list-detail-dark", dark = true) { Detail() }

    /** Vignettes gardées à 150 %, comme iOS hors tailles d'accessibilité : la ligne tient sur un écran étroit. */
    @Test
    @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun detailMedium() = capture("list-detail-150-360", fontScale = 1.5f) { Detail() }

    @Test
    @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun shoppingMedium() =
        capture("shopping-learned-150-360", fontScale = 1.5f) {
            ShoppingScreen(learned, TextFieldState(), ShoppingActions(), announce = {})
        }

    @Test
    fun detailLarge() = capture("list-detail-200", fontScale = 2f) { Detail() }

    @Test
    fun detailSwipedLight() = capture("list-detail-swiped-light", gesture = { swipeOpen("Tomates") }) { Detail() }

    @Test
    fun detailSwipedLarge() =
        capture("list-detail-swiped-200", dark = true, fontScale = 2f, gesture = { swipeOpen("Tomates") }) { Detail() }

    @Composable
    private fun Directory() = ListsScreen(lists, {}, {}, { _, _ -> }, {}, {}, role = ListsRole.Lists)

    @Test
    fun listsSwipedDark() =
        capture("lists-swiped-dark", dark = true, gesture = { swipeOpen("Courses de la semaine") }) { Directory() }

    @Test
    fun listsSwipedLarge() =
        capture("lists-swiped-200", fontScale = 2f, gesture = { swipeOpen("Courses de la semaine") }) { Directory() }

    // endregion

    // region Choix du magasin

    @Test
    fun pickerLight() = capture("store-picker-light") { StorePickerScreen(picker, TextFieldState(), pickerActions) }

    @Test
    fun pickerDark() =
        capture("store-picker-dark", dark = true) { StorePickerScreen(picker, TextFieldState(), pickerActions) }

    @Test
    fun pickerLarge() =
        capture("store-picker-200", fontScale = 2f) { StorePickerScreen(picker, TextFieldState(), pickerActions) }

    /** Demande de position (#371) : l'explication reste entière à la plus grande taille. */
    @Test
    fun pickerPermissionLarge() =
        capture("store-picker-permission-200", fontScale = 2f) {
            val asking = StorePickerUiState(phase = StorePickerPhase.PermissionNeeded)
            StorePickerScreen(asking, TextFieldState(), pickerActions)
        }

    // endregion

    // region Mode courses

    @Test
    fun shoppingLearnedLight() =
        capture(
            "shopping-learned-light",
        ) { ShoppingScreen(learned, TextFieldState(), ShoppingActions(), announce = {}) }

    @Test
    fun shoppingLearnedDark() =
        capture("shopping-learned-dark", dark = true) {
            ShoppingScreen(learned, TextFieldState(), ShoppingActions(), announce = {})
        }

    @Test
    fun shoppingLearnedLarge() =
        capture("shopping-learned-200", fontScale = 2f) {
            ShoppingScreen(learned, TextFieldState(), ShoppingActions(), announce = {})
        }

    @Test
    fun shoppingUnknownLight() =
        capture(
            "shopping-unknown-light",
        ) { ShoppingScreen(unknown, TextFieldState(), ShoppingActions(), announce = {}) }

    @Test
    fun shoppingUnknownDark() =
        capture("shopping-unknown-dark", dark = true) {
            ShoppingScreen(unknown, TextFieldState(), ShoppingActions(), announce = {})
        }

    @Test
    fun summaryLight() = capture("summary-light") { ShoppingSummaryScreen(summary, {}) }

    @Test
    fun summaryDark() = capture("summary-dark", dark = true) { ShoppingSummaryScreen(summary, {}) }

    @Test
    fun summaryLarge() = capture("summary-200", fontScale = 2f) { ShoppingSummaryScreen(summary, {}) }

    // endregion

    // region À propos

    @Test
    fun aboutLight() = capture("about-light") { AboutScreen("0.1.0 (1)", {}) }

    @Test
    fun aboutDark() = capture("about-dark", dark = true) { AboutScreen("0.1.0 (1)", {}) }

    @Test
    fun aboutLarge() = capture("about-200", fontScale = 2f) { AboutScreen("0.1.0 (1)", {}) }

    // endregion

    // region Compte (#87)

    private val emailAccount =
        AccountUiState(
            account = AccountState(AccountKind.Email, email = "lea.martin-dubois@exemple.fr", displayName = "Léa"),
        )

    // Vue Compte (#336) : quatre lignes.
    @Composable
    private fun Account() = AccountScreen(emailAccount, AccountLinks(), {})

    @Test
    fun accountLight() = capture("account-light") { Account() }

    @Test
    fun accountDark() = capture("account-dark", dark = true) { Account() }

    @Test
    fun accountLarge() = capture("account-200", fontScale = 2f) { Account() }

    // Connexion utilisateur : adresse, prénom, déconnexion, « Vos données » ; sans compte, le formulaire.
    @Composable
    private fun UserConnection() = UserConnectionScreen(emailAccount, AccountActions(), {})

    @Test
    fun userConnectionLight() = capture("user-connection-light") { UserConnection() }

    @Test
    fun userConnectionDark() = capture("user-connection-dark", dark = true) { UserConnection() }

    @Test
    fun userConnectionLarge() = capture("user-connection-200", fontScale = 2f) { UserConnection() }

    @Test
    fun userConnectionAnonymousLight() =
        capture("user-connection-anonymous-light") {
            UserConnectionScreen(AccountUiState(), AccountActions(), {}, form = UserConnectionForm())
        }

    // Bandeaux de la vue Compte : clé de session illisible (#51), compte suspendu.
    private val stuckSession = SessionResetUiState(visible = true)

    @Test
    fun accountSessionLight() =
        capture("account-session-light") {
            AccountScreen(AccountUiState(), AccountLinks(), {}, sessionReset = stuckSession)
        }

    @Test
    fun accountSessionDark() =
        capture("account-session-dark", dark = true) {
            AccountScreen(AccountUiState(), AccountLinks(), {}, sessionReset = stuckSession)
        }

    private val suspendedAccount =
        emailAccount.copy(account = emailAccount.account.copy(needsSignIn = true, suspended = true))

    @Test
    fun accountSuspendedLight() =
        capture("account-suspended-light") { AccountScreen(suspendedAccount, AccountLinks(), {}) }

    @Test
    fun accountSuspendedLarge() =
        capture("account-suspended-200", fontScale = 2f) { AccountScreen(suspendedAccount, AccountLinks(), {}) }

    // Minuteries (#308) : réglage de la sonnerie, tout autorisé puis tout refusé, et alarme en plein écran.
    @Composable
    private fun AlarmSettings(state: RecipeAlarmSettingsState = RecipeAlarmSettingsState()) =
        RecipeAlarmSettingsScreen(state, RecipeAlarmSettingsActions())

    @Test
    fun alarmSettingsLight() = capture("recipe-alarm-settings-light") { AlarmSettings() }

    @Test
    fun alarmSettingsDark() =
        capture("recipe-alarm-settings-dark", dark = true) {
            AlarmSettings(
                RecipeAlarmSettingsState(
                    playing = RecipeAlarmSound.Minuterie,
                    exactAllowed = false,
                    alertsEnabled = false,
                    fullScreen = true,
                    fullScreenAllowed = false,
                ),
            )
        }

    @Test
    fun alarmSettingsLarge() = capture("recipe-alarm-settings-200", fontScale = 2f) { AlarmSettings() }

    @Composable
    private fun RingingAlarm(hidesDetails: Boolean = false) {
        val destination = RecipeDestination("a", null, "m", null, 1, RecipeDestination.STEP_TIMER, 0)
        val timer =
            RingingTimer(
                id = java.util.UUID(0, 1),
                title = "Lasagnes aux poireaux",
                body = "Étape 4 terminée · Enfourner 45 min",
                // 19:30 dans le fuseau de la machine : même image ici et en CI.
                endsAt =
                    java.time.LocalDateTime
                        .of(2026, 12, 22, 19, 30)
                        .atZone(java.time.ZoneId.systemDefault())
                        .toInstant(),
                destination = destination,
            )
        RecipeAlarmScreen(listOf(timer), hidesDetails, onStop = {}, onOpen = {})
    }

    @Test
    fun alarmLight() = capture("recipe-alarm-light") { RingingAlarm() }

    @Test
    fun alarmHidden() = capture("recipe-alarm-hidden") { RingingAlarm(hidesDetails = true) }

    @Test
    fun alarmDark() = capture("recipe-alarm-dark", dark = true) { RingingAlarm() }

    @Test
    fun alarmLarge() = capture("recipe-alarm-200", fontScale = 2f) { RingingAlarm() }

    // Compte anonyme : « Non connecté ».
    @Test
    fun accountAnonymousLight() =
        capture("account-anonymous-light") { AccountScreen(AccountUiState(), AccountLinks(), {}) }

    @Test
    fun accountAnonymousDark() =
        capture("account-anonymous-dark", dark = true) { AccountScreen(AccountUiState(), AccountLinks(), {}) }

    // Bouton compte toujours visible (#108) : la pastille de l'initiale, une fois connecté.
    private val signedIn = ListsAccountUi(entry = AccountEntry.Account("L"), displayName = "Léa")

    @Test
    fun listsAccountLight() =
        capture(
            "lists-account-light",
        ) {
            ListsScreen(
                lists,
                {},
                {},
                { _, _ -> },
                {},
                {},
                home = noMenus,
                chrome = RootChrome(signedIn),
            )
        }

    @Test
    fun listsAccountDark() =
        capture("lists-account-dark", dark = true) {
            ListsScreen(lists, {}, {}, { _, _ -> }, {}, {}, home = noMenus, chrome = RootChrome(signedIn))
        }

    /** Aucune liste sans compte : « Se connecter » sous le texte qui le propose. */
    @Test
    fun listsEmptySignInLight() =
        capture("lists-empty-sign-in-light") {
            ListsScreen(
                ListsUiState(isLoaded = true),
                {},
                {},
                { _, _ -> },
                {},
                {},
                chrome = RootChrome(ListsAccountUi(AccountEntry.SignIn)),
                // Date fixe : l'en-tête affichait le jour du test, la capture changeait chaque jour.
                home = noMenus,
            )
        }

    @Test
    fun listsSignInLight() =
        capture("lists-sign-in-light") {
            ListsScreen(
                lists,
                {
                },
                {},
                { _, _ -> },
                {},
                {},
                home = noMenus,
                chrome =
                    RootChrome(
                        ListsAccountUi(AccountEntry.SignIn, needsAttention = true),
                    ),
            )
        }

    // À propos d'un compte e-mail.
    @Test
    fun aboutEmailLight() = capture("about-email-light") { AboutScreen("0.1.0 (1)", {}, isEmailAccount = true) }

    private val codeStep =
        AccountLinkUiState(
            AccountLinkState(
                phase = AccountLinkPhase.EnterCode,
                email = "lea@exemple.fr",
                purpose = EmailCodePurpose.Link,
            ),
            resendIn = 42,
        )

    @Test
    fun signInLight() = capture("sign-in-light") { AccountLinkScreen(AccountLinkUiState(), AccountLinkActions(), {}) }

    // Raison de la connexion (#226) : lien d'invitation, partage.
    @Test
    fun signInInvitationDark() =
        capture("sign-in-invitation-dark", dark = true) {
            AccountLinkScreen(
                AccountLinkUiState(),
                AccountLinkActions(),
                onClose = {},
                context = SignInContext.Invitation,
            )
        }

    @Test
    fun signInShareLarge() =
        capture("sign-in-share-200", fontScale = 2f) {
            AccountLinkScreen(AccountLinkUiState(), AccountLinkActions(), onClose = {}, context = SignInContext.Share)
        }

    @Test
    fun signInCodeDark() =
        capture("sign-in-code-dark", dark = true) {
            AccountLinkScreen(codeStep, AccountLinkActions(), {})
        }

    @Test
    fun signInCodeLarge() =
        capture("sign-in-code-200", fontScale = 2f) { AccountLinkScreen(codeStep, AccountLinkActions(), {}) }

    @Test
    fun signInWelcomeLight() =
        capture("sign-in-welcome-light") {
            val done = AccountLinkState(AccountLinkPhase.Done, outcome = AccountLinkOutcome.SignedIn("Léa", 2))
            AccountLinkScreen(AccountLinkUiState(done), AccountLinkActions(), {})
        }

    // endregion

    /** L'anticrénelage peut varier d'une machine à l'autre (macOS en local, Linux en CI) : 1 % de pixels tolérés. */
    private val options = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.01f))

    /** Base impossible à ouvrir (#226) : clair, sombre, et 200 % après un nouvel essai en échec. */
    @Test
    fun storeFailureLight() = capture("store-failure-light") { StoreFailureView(StorageState.Failed(), onRetry = {}) }

    @Test
    fun storeFailureDark() =
        capture("store-failure-dark", dark = true) { StoreFailureView(StorageState.Failed(), onRetry = {}) }

    @Test
    fun storeFailureLargeText() =
        capture("store-failure-font-200", fontScale = 2f) {
            StoreFailureView(StorageState.Failed(hasRetried = true), onRetry = {})
        }

    private companion object {
        /** Laisse finir les animations d'apparition (barre « Annuler », fil). */
        const val SETTLE_MS = 1_000L
    }
}
