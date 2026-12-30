package fr.parcourses.app

import androidx.annotation.DrawableRes

/**
 * Pas à pas et vidéo d'un agent (#385). Mêmes noms et mêmes textes qu'iOS, comparés à
 * `shared/test-vectors/agent-guide/guides.json`.
 */
internal data class AgentGuide(
    /** Premier paragraphe de la page de l'agent. */
    val intro: String,
    val steps: List<AgentStep> = emptyList(),
    /** `null` : pas de vidéo publiée, donc aucune ligne vidéo. */
    val video: AgentVideo? = null,
    /** Compte à utiliser, visible avant le bouton (#407). */
    val account: AgentNotice? = null,
    /** Aide au retour du navigateur, sans connexion (#407). */
    val unconnected: AgentNotice? = null,
)

internal data class AgentNotice(
    val title: String,
    val text: String,
)

internal data class AgentStep(
    val text: String,
    val note: String? = null,
) {
    /** Étape lue en une fois par TalkBack. */
    fun spoken(
        number: Int,
        count: Int,
    ) = listOfNotNull("Étape $number sur $count : $text", note).joinToString(" ")
}

/**
 * Vidéo du site, avec une musique discrète et sans paroles ; rien n'est téléchargé avant l'appui. [poster] est dans
 * l'app, donc hors ligne.
 */
internal data class AgentVideo(
    val url: String,
    val seconds: Int,
    @param:DrawableRes val poster: Int,
)

/** Ligne vidéo d'une page d'agent. */
internal enum class AgentVideoStatus(
    val title: String,
) {
    Available("Voir comment ça marche"),
    Offline("Vidéo indisponible hors connexion"),
    Failed("La vidéo n’a pas pu s’ouvrir."),
    ;

    fun detail(video: AgentVideo) =
        if (this == Available) "${video.seconds} secondes, sans paroles" else "Suivez le pas à pas ci-dessous."

    /** Ligne lue en une fois par TalkBack. */
    fun spoken(video: AgentVideo) =
        if (this == Available) {
            "$title, vidéo de ${detail(video)}. Le pas à pas écrit dit la même chose."
        } else {
            "${title.removeSuffix(".")}. ${detail(video)}"
        }
}

private val approveOnParcourses =
    AgentStep(
        "La page de Parcourses s’ouvre. Approuvez depuis l’app : QR code, ou code à saisir dans « Approuver une " +
            "connexion ».",
    )

private val allowWriting =
    AgentStep(
        "Dans Parcourses, vérifiez que votre calendrier est coché, activez « Autoriser l’écriture », confirmez que " +
            "vous avez lancé la connexion, puis « Autoriser ».",
        "Sans l’écriture, l’agent lit vos menus mais ne peut rien y ajouter.",
    )

private val findMeals = AgentStep("Retrouvez vos repas dans l’onglet Menus de Parcourses.")

private val claudeGuide =
    AgentGuide(
        "Ouvre claude.ai avec Parcourses déjà rempli. Confirmez « Ajouter », puis « Connecter » et choisissez vos " +
            "calendriers.",
        listOf(
            AgentStep("Touchez « Ajouter à Claude ». Connectez-vous à Claude si besoin."),
            AgentStep(
                "Une fenêtre s’ouvre pour ajouter un connecteur personnalisé. Le nom et l’adresse sont déjà " +
                    "remplis : touchez « Ajouter ».",
                "Si Claude affiche « Continuer », touchez-le d’abord.",
            ),
            AgentStep("Touchez « Connecter ». La page de Parcourses s’ouvre."),
            AgentStep(
                "Touchez « Ouvrir dans Parcourses ».",
                "Sur un ordinateur : scannez le QR code, ou saisissez le code dans « Approuver une connexion ».",
            ),
            allowWriting,
            AgentStep(
                "Dans une conversation avec Claude, demandez vos repas.",
                "Claude peut vous demander d’accepter chaque ajout. S’il ne trouve pas Parcourses : « + », « " +
                    "Connecteurs », puis activez Parcourses.",
            ),
            findMeals,
        ),
        AgentVideo("https://parcourses.hadrien.eu/aide/agents/claude.mp4", 53, R.drawable.agent_video_claude),
        account =
            AgentNotice(
                "Utilisez un compte Claude personnel",
                "Avec Claude Team ou Enterprise, demandez d’abord à un propriétaire de l’organisation d’ajouter le " +
                    "connecteur, puis connectez-vous ici.",
            ),
        unconnected =
            AgentNotice(
                "Claude n’est pas encore connecté",
                "Si rien ne s’est passé, vérifiez le compte sélectionné dans Claude. Choisissez votre compte " +
                    "personnel, puis touchez de nouveau « Ajouter à Claude ».",
            ),
    )

/** Aucune vidéo : le parcours n'a pas encore été essayé en vrai. */
private val grokGuide =
    AgentGuide(
        "Sur grok.com/connectors, ajoutez un nouveau connecteur personnalisé. Collez l’adresse ci-dessous, puis " +
            "connectez-vous à Parcourses et choisissez vos calendriers.",
        listOf(
            AgentStep("Touchez « Copier l’adresse »."),
            AgentStep("Dans un navigateur, ouvrez grok.com/connectors et connectez-vous à Grok."),
            AgentStep(
                "Ajoutez un nouveau connecteur, puis choisissez un connecteur personnalisé.",
                "Si Grok s’affiche en anglais : « New Connector », puis « Custom ».",
            ),
            AgentStep("Collez l’adresse de Parcourses et lancez la connexion."),
            approveOnParcourses,
            allowWriting,
            AgentStep("Dans une conversation avec Grok, demandez vos repas."),
            findMeals,
        ),
    )

private val chatGPTGuide =
    AgentGuide(
        "Sur chatgpt.com, avec ChatGPT Business, Enterprise ou Edu : Plugins, « + », puis « Ajouter un serveur MCP " +
            "personnalisé ». Collez l’adresse ci-dessous et choisissez l’authentification OAuth.",
        listOf(
            AgentStep("Touchez « Partager l’adresse » et envoyez-la à votre ordinateur."),
            AgentStep(
                "Sur l’ordinateur, dans chatgpt.com, ouvrez « Plugins », puis « + » et « Ajouter un serveur MCP " +
                    "personnalisé ».",
            ),
            AgentStep(
                "Nommez-le Parcourses, collez l’adresse sous « Connexion » et choisissez l’authentification OAuth.",
            ),
            AgentStep("Cochez « Je comprends et souhaite continuer », puis « Créer en tant que plugin »."),
            AgentStep("Choisissez « Installer le plugin », puis « Connecter »."),
            approveOnParcourses,
            allowWriting,
            AgentStep(
                "Dans une nouvelle conversation, tapez @, choisissez Parcourses et demandez vos repas.",
                "ChatGPT peut vous demander de confirmer chaque ajout.",
            ),
            findMeals,
        ),
        AgentVideo("https://parcourses.hadrien.eu/aide/agents/chatgpt.mp4", 59, R.drawable.agent_video_chatgpt),
    )

private val otherGuide = AgentGuide("Ajoutez cette adresse comme serveur MCP distant, avec une connexion OAuth.")

internal val AgentClient.guide: AgentGuide
    get() =
        when (this) {
            AgentClient.Claude -> claudeGuide
            AgentClient.Grok -> grokGuide
            AgentClient.ChatGPT -> chatGPTGuide
            AgentClient.Other -> otherGuide
        }
