package fr.parcourses.core.data.moderation

/** Message bref après un signalement ou un blocage (Snackbar). */
sealed interface ModerationOutcome {
    data object Reported : ModerationOutcome

    /** [leftList] : nom de la liste quittée (le compte bloqué en était propriétaire), sinon `null`. */
    data class Blocked(
        val name: String?,
        val leftList: String? = null,
    ) : ModerationOutcome

    /** « Signaler et bloquer ». */
    data class ReportedAndBlocked(
        val name: String?,
        val leftList: String? = null,
    ) : ModerationOutcome

    data class ProductReported(
        val label: String,
    ) : ModerationOutcome

    /**
     * La cible n'existe plus (`not_found` : invitation expirée ou acceptée ailleurs, membre parti, liste quittée).
     * Réessayer échouerait toujours : l'écran la retire au lieu de proposer de réessayer (même nom qu'iOS, `gone`).
     */
    data object Gone : ModerationOutcome

    /** [block] : blocage seul (« Le blocage n'a pas abouti »), sinon un signalement. */
    data class Failed(
        val kind: ContentReportErrorKind,
        val block: Boolean = false,
    ) : ModerationOutcome
}
