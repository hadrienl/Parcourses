package fr.parcourses.core.data.moderation

/** Message bref après un signalement ou un blocage (Snackbar). */
sealed interface ModerationNotice {
    data object Reported : ModerationNotice

    /** [leftList] : nom de la liste quittée (le compte bloqué en était propriétaire), sinon `null`. */
    data class Blocked(
        val name: String?,
        val leftList: String? = null,
    ) : ModerationNotice

    /** « Signaler et bloquer ». */
    data class ReportedAndBlocked(
        val name: String?,
        val leftList: String? = null,
    ) : ModerationNotice

    data class ProductReported(
        val label: String,
    ) : ModerationNotice

    /** [block] : blocage seul (« Le blocage n'a pas abouti »), sinon un signalement. */
    data class Failed(
        val kind: ContentReportErrorKind,
        val block: Boolean = false,
    ) : ModerationNotice
}
