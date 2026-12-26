package fr.parcourses.app

import fr.parcourses.feature.lists.MenuModeration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Signaler et bloquer depuis les menus (#173, lot 3) ; `null` sans serveur. */
internal fun menuModeration(
    state: MenusState,
    scope: CoroutineScope,
): MenuModeration? =
    MenuModeration(
        onReport = { target, block -> scope.launch { state.report(target, block) } },
        onBlock = { target -> scope.launch { state.block(target) } },
    ).takeIf { state.canModerate }

/**
 * Instantané sans la cible [id] d'un signalement (invitation ou calendrier), ni les invitations et calendriers du
 * compte bloqué [userId] (#173).
 */
internal fun JsonObject.withoutModerated(
    id: String,
    userId: String?,
): JsonObject {
    val leaves = { row: JsonObject -> row.text("id") == id || (userId != null && row.text("owner_id") == userId) }
    val left = rows("calendars").filter(leaves).map { it.text("id") }.toSet()
    val kept =
        mapOf(
            "calendars" to rows("calendars").filterNot(leaves),
            "invitations" to rows("invitations").filterNot(leaves),
            "entries" to rows("entries").filterNot { it.text("calendar_id") in left },
            "batches" to rows("batches").filterNot { it.text("calendar_id") in left },
        ).filterKeys { it in this }
    return JsonObject(this + kept.mapValues { JsonArray(it.value) })
}
