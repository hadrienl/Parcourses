package fr.parcourses.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import fr.parcourses.core.data.sync.AccountKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import java.time.LocalDate

/**
 * Identifiant du compte e-mail de la session, relu par [read] à chaque changement de session ([changes]) : d'un compte
 * e-mail à un autre, le type ne change pas. `null` : compte anonyme, ou session illisible.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun emailAccountIds(
    kind: Flow<AccountKind>,
    changes: Flow<Int>,
    read: suspend () -> String?,
): Flow<String?> =
    combine(kind, changes) { current, _ -> current }
        .mapLatest { if (it == AccountKind.Email) read() else null }
        .distinctUntilChanged()

/**
 * Autre compte, par son type [kind] ou son identifiant [accountId] : la semaine, le jour, la recherche et la recette de
 * l'ancien se ferment. Rend un numéro qui augmente à chaque compte e-mail différent, pour un état des menus neuf. Une
 * recréation de l'activité, ou un identifiant pas encore lu (`null`), ne change rien.
 */
@Composable
internal fun followAccount(
    kind: AccountKind,
    accountId: String?,
    navigation: AppNavigation,
): Int {
    var seenKind by rememberSaveable { mutableStateOf(kind) }
    var seenId by rememberSaveable { mutableStateOf<String?>(null) }
    var switches by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(kind) {
        if (kind != seenKind) navigation.closeMenusRoutes(LocalDate.now())
        seenKind = kind
        if (kind != AccountKind.Email) seenId = null
    }
    LaunchedEffect(accountId) {
        if (accountId == null) return@LaunchedEffect
        if (seenId != null && seenId != accountId) {
            navigation.closeMenusRoutes(LocalDate.now())
            switches++
        }
        seenId = accountId
    }
    return switches
}
