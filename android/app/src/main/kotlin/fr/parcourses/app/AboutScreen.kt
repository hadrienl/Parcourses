package fr.parcourses.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.CapsText
import fr.parcourses.core.designsystem.FloatingBarsScaffold
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.OsmAttribution
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.type
import fr.parcourses.feature.lists.RULES_URL

/** Politique de confidentialité publiée sur le site (#87, lot 87.8), la même pour tous les builds. */
const val PRIVACY_POLICY_URL = "https://parcourses.hadrien.eu/confidentialite/"

/**
 * Demande écrite de suppression d'un compte e-mail (#122) : même adresse et même objet que `/supprimer-mes-donnees/`
 * (iOS : `PrivacyLinks.deletionRequest`).
 */
const val DELETION_REQUEST_URI = "mailto:parcourses@hadrien.eu?subject=Supprimer%20mes%20donn%C3%A9es"

/** Contact de l'équipe (#173 §7) : questions, contenus choquants, abus ; réponse aux signalements sous 24 h. */
const val CONTACT_EMAIL = "parcourses@hadrien.eu"
const val CONTACT_URI = "mailto:$CONTACT_EMAIL"

/** Objet de la demande, aussi passé à part : toutes les messageries ne lisent pas celui de l'adresse `mailto:`. */
const val DELETION_REQUEST_SUBJECT = "Supprimer mes données"

/** Réglage « Couleurs du mois » (#285). */
class AppearanceSetting(
    val monthlyColors: Boolean = true,
    val onMonthlyColors: (Boolean) -> Unit = {},
)

/**
 * « À propos », ouvert depuis la vue Compte (iOS : `AboutView`, lot 9.12, au thème Marché) : d'où viennent les
 * magasins (OpenStreetMap, ODbL), ce que l'app enregistre et pourquoi, la police embarquée et la version. Mêmes textes
 * qu'iOS.
 *
 * En tête, « Couleurs du mois » (#285), le seul réglage de la page. Le reste informe (#336) : la suppression est dans
 * Compte, Connexion utilisateur, avec ou sans compte e-mail.
 *
 * Les textes sur les données suivent le type de compte (#87, lot 87.8, iOS : `isEmailAccount`) : identifiant anonyme,
 * ou compte e-mail (adresse et prénom), purgé après 3 ans sans utilisation, pas 365 jours. Le lien vers la politique
 * de confidentialité est là pour tous, avec ou sans serveur.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    version: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    localOnly: Boolean = false,
    isEmailAccount: Boolean = false,
    appearance: AppearanceSetting = AppearanceSetting(),
) = KitchenTheme {
    val scroll = rememberScrollState()
    FloatingBarsScaffold(
        color = Kitchen.colors.canvas,
        scroll = scroll,
        modifier = modifier,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                title = { Text(stringResource(R.string.about_title), Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.about_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(padding)
                .padding(vertical = TicketDimens.spaceS),
            verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceM),
        ) {
            InfoSection(stringResource(R.string.appearance_title)) {
                SwitchRow(
                    stringResource(R.string.appearance_monthly_colors),
                    stringResource(R.string.appearance_monthly_colors_text),
                    appearance.monthlyColors,
                    appearance.onMonthlyColors,
                    Modifier.testTag(TAG_MONTHLY_COLORS),
                )
            }
            InfoSection(stringResource(R.string.about_data_title)) {
                InfoParagraph(stringResource(R.string.about_data_body))
                OsmAttribution(textAlign = TextAlign.Start)
            }
            PrivacySection(localOnly = localOnly, isEmailAccount = isEmailAccount)
            ContactSection()
            InfoSection(stringResource(R.string.about_font_title)) {
                InfoParagraph(stringResource(R.string.about_font_body))
            }
            InfoSection(stringResource(R.string.about_version_title)) {
                InfoParagraph(version)
            }
        }
    }
}

/** Ce que l'app enregistre et pourquoi. Avec un serveur, où supprimer ces données. */
@Composable
private fun PrivacySection(
    localOnly: Boolean,
    isEmailAccount: Boolean,
) {
    InfoSection(stringResource(R.string.about_privacy_title)) {
        InfoParagraph(stringResource(R.string.about_privacy_tracking))
        // Compte e-mail : les données sont rattachées au compte, plus à un identifiant anonyme (texte iOS).
        InfoParagraph(
            stringResource(if (isEmailAccount) R.string.about_privacy_data_email else R.string.about_privacy_data),
        )
        InfoParagraph(stringResource(R.string.about_privacy_catalog))
        InfoParagraph(stringResource(R.string.about_privacy_location))
        // Seulement avec un serveur : sans lui, rien n'en part. Compte e-mail : purge après 3 ans sans utilisation, pas
        // 365 jours (#118, #122).
        if (!localOnly) {
            val deletion =
                if (isEmailAccount) {
                    R.string.about_privacy_deletion_account
                } else {
                    R.string.about_privacy_deletion
                }
            InfoParagraph(stringResource(deletion))
        }
        // Même sans serveur : la politique décrit aussi ce qui reste sur l'appareil.
        PrivacyPolicyLink()
    }
}

/**
 * « Contact » (#173, App Review 1.2) : l'adresse de l'équipe, qui ouvre la messagerie, et les règles d'utilisation,
 * ouvertes dans le navigateur. Chaque lien est une ligne d'au moins 48 dp, nommée pour TalkBack.
 */
@Composable
private fun ContactSection() {
    InfoSection(stringResource(R.string.about_contact_title)) {
        InfoParagraph(stringResource(R.string.about_contact_body))
        AboutLink(
            text = CONTACT_EMAIL,
            url = CONTACT_URI,
            action = stringResource(R.string.about_contact_action),
            tag = TAG_CONTACT_MAIL,
        )
        AboutLink(
            text = stringResource(R.string.about_rules),
            url = RULES_URL,
            action = stringResource(R.string.about_rules_action),
            tag = TAG_RULES,
        )
    }
}

/** Lien souligné sur toute la largeur, cible d'au moins 48 dp. Sans application pour l'ouvrir : rien ne se passe. */
@Composable
private fun AboutLink(
    text: String,
    url: String,
    action: String,
    tag: String,
) {
    val uriHandler = LocalUriHandler.current
    Text(
        buildAnnotatedString { withLink(LinkAnnotation.Url(url)) { append(text) } },
        style = MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.Underline),
        color = Ticket.colors.ink,
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = TicketDimens.touchMin)
                .clickable(onClickLabel = action) { runCatching { uriHandler.openUri(url) } }
                .wrapContentHeight(Alignment.CenterVertically)
                .padding(horizontal = TicketDimens.spaceM, vertical = 2.dp)
                .testTag(tag),
    )
}

/** Section d'une page de Compte : [title] lu comme un titre, sa carte, puis [footer], qui l'explique. */
@Composable
internal fun InfoSection(
    title: String? = null,
    footer: String? = null,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs)) {
        if (title != null) {
            CapsText(
                title,
                style = Ticket.type.aisle,
                color = Ticket.colors.inkMuted,
                heading = true,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = TicketDimens.spaceL),
            )
        }
        InfoCard(content)
        if (footer != null) {
            Text(
                footer,
                style = MaterialTheme.typography.bodySmall,
                color = Ticket.colors.inkMuted,
                modifier = Modifier.fillMaxWidth().padding(horizontal = TicketDimens.spaceL),
            )
        }
    }
}

/** Carte Marché d'un écran d'information (`kitchenRow` d'iOS). */
@Composable
internal fun InfoCard(content: @Composable () -> Unit) {
    Column(
        Modifier
            .padding(horizontal = TicketDimens.spaceM)
            .fillMaxWidth()
            .clip(RoundedCornerShape(Kitchen.Radius.card))
            .background(Kitchen.colors.card)
            .padding(vertical = TicketDimens.spaceXs),
    ) { content() }
}

@Composable
internal fun InfoParagraph(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = Ticket.colors.ink,
        modifier = Modifier.fillMaxWidth().padding(horizontal = TicketDimens.spaceM, vertical = 2.dp),
    )
}

/**
 * « Politique de confidentialité », ouverte dans le navigateur. Toute la ligne est une cible d'au moins 48 dp, annoncée
 * « Ouvrir la politique de confidentialité dans le navigateur » par TalkBack.
 */
@Composable
private fun PrivacyPolicyLink() {
    val uriHandler = LocalUriHandler.current
    Text(
        buildAnnotatedString {
            withLink(LinkAnnotation.Url(PRIVACY_POLICY_URL)) { append(stringResource(R.string.about_privacy_policy)) }
        },
        style = MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.Underline),
        color = Ticket.colors.ink,
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = TicketDimens.touchMin)
                .clickable(onClickLabel = stringResource(R.string.about_privacy_policy_action)) {
                    uriHandler.openUri(PRIVACY_POLICY_URL)
                }.wrapContentHeight(Alignment.CenterVertically)
                .padding(horizontal = TicketDimens.spaceM, vertical = 2.dp)
                .testTag(TAG_PRIVACY_POLICY),
    )
}

internal const val TAG_MONTHLY_COLORS = "settings.monthlyColors"
internal const val TAG_PRIVACY_POLICY = "about-privacy-policy"
internal const val TAG_CONTACT_MAIL = "about-contact-mail"
internal const val TAG_RULES = "about-rules"
