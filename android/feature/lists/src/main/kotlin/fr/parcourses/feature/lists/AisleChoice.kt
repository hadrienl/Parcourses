package fr.parcourses.feature.lists

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.parcourses.core.data.AnalyzedEntry
import fr.parcourses.core.designsystem.AisleOption
import fr.parcourses.core.designsystem.AisleSheet
import fr.parcourses.core.designsystem.AisleTarget
import fr.parcourses.core.designsystem.ItemEditSheet
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.categoryIcon
import fr.parcourses.core.designsystem.isLargeText
import fr.parcourses.core.designsystem.rememberAnnouncer
import fr.parcourses.core.dictation.DictationHost
import fr.parcourses.core.dictation.ScreenDictation
import kotlinx.coroutines.delay

/**
 * Choix du rayon d'un article (#186) : [onOffer] ouvre la feuille depuis la pastille, [onRow] depuis l'action TalkBack
 * d'une ligne ; [onPick] range l'article, [onClose] referme sans rien écrire ; [onAnnounced], rangement
 * annoncé à TalkBack.
 */
class AisleChoice(
    val onOffer: () -> Unit = {},
    val onRow: (ItemRow) -> Unit = {},
    val onPick: (categoryId: String) -> Unit = {},
    val onClose: () -> Unit = {},
    val onAnnounced: () -> Unit = {},
)

/** Feuilles de l'écran Liste : dictée, panneau de l'article et choix du rayon. */
@Composable
internal fun DetailSheets(
    state: ListDetailUiState,
    itemEditing: ItemEditing,
    aisleChoice: AisleChoice,
    dictation: ScreenDictation?,
    onDictated: suspend (List<AnalyzedEntry>) -> Int,
) {
    // Panneau de dictée (#166), non modal ; une autre feuille, une erreur ou la lecture seule le ferme.
    dictation?.let {
        val sheet = state.editing != null || state.choosingAisle != null
        val readOnly = state.isMissing || !state.sharing.capabilities.canEditItems
        DictationHost(it, blocked = sheet || readOnly || state.errorDetail != null, onDictated)
    }
    state.editing?.let { target ->
        ItemEditSheet(
            target,
            onSave = itemEditing.onSave,
            onDismiss = itemEditing.onClose,
            categoryOf = { itemEditing.categoryOf(target, it) },
        )
    }
    state.choosingAisle?.let { AisleSheet(it, onPick = aisleChoice.onPick, onDismiss = aisleChoice.onClose) }
    AisleAnnouncement(state.filedAisle, aisleChoice.onAnnounced)
}

/**
 * Article rangé (#186), une fois l'écriture faite : « X, rayon Y ». Lu une seule fois : ni au retour sur l'écran, ni
 * après une rotation.
 */
@Composable
private fun AisleAnnouncement(
    filed: AisleTarget?,
    onAnnounced: () -> Unit,
) {
    var current by remember { mutableStateOf<AisleTarget?>(null) }
    val announcer = rememberAnnouncer()
    val announcement =
        current?.let { stringResource(R.string.detail_aisle_filed, it.label, AisleOption.label(it.categoryId)) }
    // Région polie, seule voie d'annonce à partir de l'API 36 ; vide, TalkBack ne s'y arrête pas.
    if (announcer == null) {
        Box(
            Modifier.size(1.dp).semantics {
                liveRegion = LiveRegionMode.Polite
                announcement?.let { contentDescription = it }
            },
        )
    }
    LaunchedEffect(filed) {
        if (filed == null) return@LaunchedEffect
        current = filed
        onAnnounced()
    }
    LaunchedEffect(announcement) {
        if (announcement == null) return@LaunchedEffect
        announcer?.invoke(announcement)
        delay(ANNOUNCEMENT_MS)
        current = null
    }
}

/**
 * Article non reconnu (#186), à la place des propositions : « Ranger « attrape-mouches » ». Il est déjà dans la liste,
 * on peut l'ignorer. Trois lignes au plus ; TalkBack lit le nom entier. Le clavier ouvert revient après la feuille.
 */
@Composable
internal fun AisleOffer(
    offer: AisleTarget,
    isChoosing: Boolean,
    onClick: () -> Unit,
) {
    val description = stringResource(R.string.detail_aisle_offer_description, offer.label)
    val keyboard = LocalSoftwareKeyboardController.current
    val isKeyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    // La pastille disparaît avec le choix : le clavier est rouvert à ce moment-là, ou à la fermeture de la feuille.
    var reopensKeyboard by remember { mutableStateOf(false) }
    DisposableEffect(isChoosing) {
        onDispose {
            if (isChoosing && reopensKeyboard) {
                keyboard?.show()
                reopensKeyboard = false
            }
        }
    }
    AssistChip(
        onClick = {
            reopensKeyboard = isKeyboardOpen
            onClick()
        },
        label = {
            Text(
                stringResource(R.string.detail_aisle_offer, offer.label),
                maxLines = AISLE_OFFER_MAX_LINES,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(vertical = TicketDimens.spaceXs),
            )
        },
        leadingIcon =
            if (isLargeText()) {
                null
            } else {
                {
                    Icon(
                        painterResource(categoryIcon(offer.categoryId)),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                }
            },
        colors =
            AssistChipDefaults.assistChipColors(
                containerColor = Ticket.colors.paper,
                labelColor = Ticket.colors.ink,
                leadingIconContentColor = Ticket.colors.accent,
            ),
        modifier =
            Modifier
                .sizeIn(minHeight = TicketDimens.touchMin)
                .semantics { contentDescription = description }
                .testTag(TAG_AISLE_OFFER),
    )
}

internal const val TAG_AISLE_OFFER = "aisleOffer"

private const val AISLE_OFFER_MAX_LINES = 3

/** Le temps que TalkBack lise l'annonce du rayon. */
private const val ANNOUNCEMENT_MS = 4_000L
