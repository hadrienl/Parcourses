package fr.parcourses.core.data.moderation

/** Message montré après l'échec d'un signalement ou d'un blocage (#173 §7, vecteur `moderation/001`). */
enum class ContentReportErrorKind(
    val wireName: String,
) {
    /** « Trop de signalements aujourd'hui. Réessayez demain. » */
    ReportLimit("reportLimit"),

    /** Cible disparue ou devenue invisible (`not_found`) : message générique. */
    NotFound("notFound"),

    /** « Pas de connexion. Réessayez plus tard. » : rien n'est mis en file. */
    Offline("offline"),

    /** Refus ou panne : message générique. */
    Unknown("unknown"),
}

/** Règles pures de la modération, mêmes réponses qu'iOS (`ModerationDecisions`). */
object ModerationDecisions {
    /**
     * Vecteur `moderation/001` : message stable de la RPC ou de l'Edge Function `report-content` (contrat #173 §4),
     * `null` sans réponse. Tout autre message (`invalid_kind`, `invalid_block`, `rpc_failed`…) : générique.
     */
    fun reportErrorKind(error: String?): ContentReportErrorKind =
        when (error) {
            null -> ContentReportErrorKind.Offline
            "report_limit" -> ContentReportErrorKind.ReportLimit
            "not_found" -> ContentReportErrorKind.NotFound
            else -> ContentReportErrorKind.Unknown
        }

    /**
     * Une suggestion peut être signalée seulement si elle vient du catalogue commun : un produit, jamais un libellé
     * déjà saisi par la personne (historique).
     */
    fun isReportableSuggestion(
        productId: String?,
        useCount: Int,
    ): Boolean = productId != null && useCount == 0
}
