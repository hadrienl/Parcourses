package fr.parcourses.app

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import fr.parcourses.core.data.moderation.ModerationService
import fr.parcourses.core.designsystem.DishPhotos
import fr.parcourses.core.model.MenusAgentCard
import fr.parcourses.core.model.agentCard
import fr.parcourses.core.network.RemoteGateway
import fr.parcourses.feature.lists.MenuDayView
import fr.parcourses.feature.lists.MenuWeek
import fr.parcourses.feature.lists.MenusActions
import fr.parcourses.feature.lists.MenusUi
import fr.parcourses.feature.lists.MenusView
import fr.parcourses.feature.lists.RecipeBook
import fr.parcourses.feature.lists.RootChrome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate

/**
 * Écran Menus : consultation, partage et courses ; les plats restent édités par l'agent. [state] est partagé avec
 * l'accueil (#226) : même calendrier choisi, mêmes données. [week] : lundi affiché à l'ouverture.
 */
@Composable
internal fun MenusRoute(
    state: MenusState,
    week: String,
    signedOut: Boolean,
    chrome: RootChrome,
    navigation: MenusNavigation,
) {
    val today = menusToday(state, signedOut)
    val activity = LocalActivity.current
    // Écran quitté, et non activité recréée par une rotation : le dialogue ouvert et sa saisie restent alors.
    DisposableEffect(state) { onDispose { if (activity?.isChangingConfigurations != true) state.left() } }
    val scope = rememberCoroutineScope()
    // Semaine affichée : gardée sous la vue jour et à la rotation.
    var shown by rememberSaveable { mutableStateOf(week) }
    val start = MenuWeek.start(of = MenuWeek.date(shown) ?: today)
    ShowFirstMeal(state, start, today) { shown = it.toString() }
    val answer = { kind: String, id: String ->
        scope.launch { state.action(kind, buildJsonObject { put("id", id) }) }
        Unit
    }
    // « Bloquer {prénom} » sur un calendrier partagé (#173).
    LaunchedEffect(state, state.selectedId, state.hasSnapshot, state.offline, signedOut) {
        if (!signedOut && !state.offline) state.loadOwnerName()
    }
    MenusView(
        state.ui(start, today).copy(signedOut = signedOut),
        MenusActions(
            onWeek = { shown = it.toString() },
            onCalendar = state::choose,
            onDay = navigation.onDay,
            onCook = { navigation.onCook(it.id) },
            onCreate = { state.dialog = "create" },
            onShare = { scope.launch { state.show("share") } },
            onAgents = navigation.onAgents,
            onShopping = { scope.launch { state.show("period") } },
            onAccept = { answer("invitation_accept", it.id) },
            onDecline = { answer("invitation_decline", it.id) },
            onRetry = {
                state.error = null
                scope.launch { state.reload() }
            },
            moderation = menuModeration(state, scope),
            // Prénom du propriétaire pas lu à l'ouverture de l'écran : nouvel essai avant « Bloquer {prénom} ».
            onOpenActions = { if (!signedOut) scope.launch { state.loadOwnerName() } },
            onOutcomeShown = { state.moderationOutcome = null },
            onAllowWriting = { agent, calendar -> scope.launch { state.allowWriting(agent, calendar) } },
        ),
        chrome,
    )
    MenuDialogs(state, start, openList = navigation.onGeneratedList)
}

/**
 * Premiers plats d'un calendrier vide (#385) : si la semaine en cours, affichée, n'en a aucun, l'écran passe à la leur.
 * Seulement après une carte d'aide : un calendrier déjà rempli ne change jamais de semaine tout seul.
 */
@Composable
private fun ShowFirstMeal(
    state: MenusState,
    shown: LocalDate,
    today: LocalDate,
    onWeek: (LocalDate) -> Unit,
) {
    // Calendrier dont la carte a été montrée. Gardé sous la page « Connexion agents » et à la rotation : le plat peut
    // arriver pendant ce temps.
    var helped by rememberSaveable { mutableStateOf<String?>(null) }
    val calendar = state.selectedId
    val menus = state.menus
    LaunchedEffect(menus, calendar) {
        val dates = menus.entries.filter { it.calendarId == calendar }.mapNotNull { MenuWeek.date(it.date) }
        if (menus.agentCard(calendar) != null) {
            helped = calendar
        } else if (helped != calendar) {
            helped = null
        } else if (dates.isNotEmpty()) {
            helped = null
            MenusAgentCard.firstMealWeek(wasEmpty = true, dates, shown, today)?.let(onWeek)
        }
    }
}

/** Vue d'un jour des menus, posée sur sa semaine. */
@Composable
internal fun MenuDayRoute(
    state: MenusState,
    day: String,
    onBack: () -> Unit,
    onCook: (String) -> Unit,
) {
    val today = menusToday(state)
    MenuDayView(state.ui(MenuWeek.start(of = today), today), day, onBack, onCook = { onCook(it.id) })
}

/** Carnet de recettes du calendrier choisi. */
@Composable
internal fun RecipesRoute(
    state: MenusState,
    signedOut: Boolean,
    chrome: RootChrome,
    onCook: (String) -> Unit,
) {
    val today = menusToday(state, signedOut)
    val menus = state.ui(MenuWeek.start(of = today), today).copy(signedOut = signedOut)
    RecipeBook(
        menus,
        onOpen = { onCook(it.id) },
        chrome,
        onOpenFavorite = { onCook(it.id) },
        importRecipe = { saved -> RecipePhotoImportButton(state, saved) },
    )
}

private fun MenusState.ui(
    week: LocalDate,
    today: LocalDate,
) = MenusUi(
    snapshot = menus,
    calendarId = selectedId,
    week = week,
    today = today,
    cooked = cooked,
    cookedReady = cookedReady,
    photosReady = photosReady,
    hasSnapshot = hasSnapshot && !awaitsFirstCalendar,
    offline = offline,
    busy = busy,
    error = error,
    errorCount = errorCount,
    ownerName = ownerName,
    outcome = moderationOutcome,
    moderating = moderating,
    writingFailed = writingFailedFor != null && writingFailedFor == selectedId,
)

/**
 * Relit les menus toutes les 3 s tant que l'écran est visible ; rend le jour courant, relu au même rythme.
 * [signedOut] : sans compte e-mail, rien n'est demandé au serveur.
 */
@Composable
private fun menusToday(
    state: MenusState,
    signedOut: Boolean = false,
): LocalDate {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(state, lifecycle, signedOut) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                today = LocalDate.now()
                if (!state.busy && !signedOut) state.reload()
                delay(MENU_POLL_MILLIS)
            }
        }
    }
    return today
}

/**
 * État des menus partagé par l'accueil et l'écran Menus. Un compte e-mail reconnecté ([emailAccount]), ou un autre
 * compte e-mail ([switches], voir [followAccount]), reçoit un état neuf : les plats du compte précédent ne sont pas
 * gardés en mémoire, et les rappels « à lancer la veille », annulés à la déconnexion, sont reprogrammés (#225).
 */
@Composable
internal fun rememberMenusState(
    gateway: RemoteGateway?,
    emailAccount: Boolean,
    switches: Int = 0,
    images: MenuImageAccess? = null,
    moderation: ModerationService? = null,
    prepareList: suspend (String) -> Unit,
): MenusState {
    val context = LocalContext.current
    // Gardé à travers une recréation de l'activité (rotation) : calendrier choisi, dialogue ouvert, membres et agents
    // lus (#226, écarts 7 et 12). Rien ici ne tient l'activité : seulement l'application et ses préférences.
    return retain(gateway, emailAccount, switches) {
        val app = context.applicationContext
        val density = Density(app)
        lateinit var state: MenusState
        state =
            MenusState(
                gateway,
                context.getSharedPreferences("menus", 0),
                prepareList,
                RecipeStepNotifications(app),
                scheduleReminders = { entries -> RecipeStartReminders.schedule(app, state.accountId, entries) },
                remindersInPlace = { RecipeStartReminders.areScheduled(state.accountId, it) },
                preparePhotos = { entries ->
                    withContext(Dispatchers.Default) {
                        DishPhotos.prepare(app, density, entries.map { it.recipe.ingredients })
                    }
                },
                images = images,
                favoriteReminders = RecipeFavoriteReminders(app),
                moderation = moderation,
                removeRecipePhoto = { id -> RecipePhotoStore.remove(app, id) },
            )
        state
    }
}
