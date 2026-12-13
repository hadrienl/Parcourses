package fr.parcourses.app

import java.time.Instant
import java.util.UUID
import kotlin.math.ceil

internal object RecipeStepDuration {
    private val structured = Regex("""PT(?:[0-9]+(?:\.[0-9]+)?H)?(?:[0-9]+(?:\.[0-9]+)?M)?(?:[0-9]+(?:\.[0-9]+)?S)?""")
    private val token = Regex("""(?<![\p{L}\p{N}.,+−-])([0-9]+)\h*(heures?|h|minutes?|mins?|secondes?|secs?|s)(?![\p{L}\p{N}])""")
    private val rangePrefix = Regex("""[0-9]\h*(?:à|a|et|ou|[-–—/])\h*$""")
    private const val UNITS = "HMS"

    fun seconds(
        timeRequired: String?,
        text: String,
    ): Int? {
        val explicit = timeRequired?.takeIf(structured::matches)?.let(RecipeDuration::seconds)
        if (explicit != null && explicit > 0) return ceil(explicit).toInt()

        val lower = text.lowercase()
        val matches = token.findAll(lower).iterator()
        if (!matches.hasNext()) return null
        val first = matches.next()
        if (rangePrefix.containsMatchIn(lower.substring(0, first.range.first))) return null

        val iso = StringBuilder("PT")
        var previousUnit = -1
        var end = first.range.first
        for (match in sequenceOf(first) + matches.asSequence()) {
            val (number, unitName) = match.destructured
            val unit = when (unitName.first()) {
                'h' -> 0
                'm' -> 1
                else -> 2
            }
            if (unit <= previousUnit || !lower.substring(end, match.range.first).all(Char::isWhitespace)) return null
            iso.append(number).append(UNITS[unit])
            previousUnit = unit
            end = match.range.last + 1
        }
        return RecipeDuration.seconds(iso.toString())?.takeIf { it > 0 }?.toInt()
    }
}

/** Échéance locale. Une instance identifie une seule mise en route. */
internal data class RecipeStepTimer(
    val id: UUID,
    val durationSeconds: Int,
    val endsAt: Instant,
) {
    fun remainingSeconds(now: Instant): Int = ceil(remaining(now)).toInt()

    fun elapsedFraction(now: Instant): Double = 1 - remaining(now) / durationSeconds

    private fun remaining(now: Instant): Double =
        ((endsAt.epochSecond - now.epochSecond) + (endsAt.nano - now.nano) / 1_000_000_000.0)
            .coerceIn(0.0, durationSeconds.toDouble())

    companion object {
        fun start(
            durationSeconds: Int,
            now: Instant,
        ): RecipeStepTimer = RecipeStepTimer(UUID.randomUUID(), durationSeconds, now.plusSeconds(durationSeconds.toLong()))

        fun isDue(
            id: UUID,
            current: RecipeStepTimer?,
            now: Instant,
        ): Boolean = current?.id == id && current.endsAt <= now
    }
}
