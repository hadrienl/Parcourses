package fr.parcourses.app

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.util.UUID
import kotlin.math.ceil

internal object RecipeStepDuration {
    private val structured =
        Regex("""PT(?:[0-9]+(?:\.[0-9]+)?H)?(?:[0-9]+(?:\.[0-9]+)?M)?(?:[0-9]+(?:\.[0-9]+)?S)?""")
    private val token =
        Regex("""(?<![\p{L}\p{N}.,+−-])([0-9]+)\h*(heures?|h|minutes?|mins?|secondes?|secs?|s)(?![\p{L}\p{N}])""")
    private val rangePrefix = Regex("""[0-9]\h*(?:à|a|et|ou|[-–—/])\h*$""")
    private const val UNITS = "HMS"

    fun seconds(
        timeRequired: String?,
        text: String,
    ): Int? {
        val explicit = timeRequired?.takeIf(structured::matches)?.let(RecipeDuration::seconds)
        return if (explicit != null && explicit > 0) ceil(explicit).toInt() else textSeconds(text)
    }

    private fun textSeconds(text: String): Int? {
        val lower = text.lowercase()
        val matches = token.findAll(lower).toList()
        val first = matches.firstOrNull() ?: return null
        val units = matches.map { it.groupValues[2].first().uppercaseChar() }
        val followsRange = rangePrefix.containsMatchIn(lower.substring(0, first.range.first))
        val ordered = units.zipWithNext().all { (left, right) -> UNITS.indexOf(left) < UNITS.indexOf(right) }
        val contiguous =
            matches.zipWithNext().all { (left, right) ->
                lower.substring(left.range.last + 1, right.range.first).all(Char::isWhitespace)
            }
        return if (followsRange || !ordered || !contiguous) {
            null
        } else {
            val iso =
                matches.zip(units).joinToString(separator = "", prefix = "PT") { (match, unit) ->
                    match.groupValues[1] + unit
                }
            RecipeDuration.seconds(iso)?.takeIf { it > 0 }?.toInt()
        }
    }
}

/** Échéance locale. Une instance identifie une seule mise en route. */
internal data class RecipeStepTimer(
    val id: UUID,
    val durationSeconds: Int,
    val endsAt: Instant,
    val title: String = "",
    val body: String = "",
) {
    fun remainingSeconds(now: Instant): Int = ceil(remaining(now)).toInt()

    fun elapsedFraction(now: Instant): Double = 1 - remaining(now) / durationSeconds

    private fun remaining(now: Instant): Double =
        ((endsAt.epochSecond - now.epochSecond) + (endsAt.nano - now.nano) / NANOS_PER_SECOND)
            .coerceIn(0.0, durationSeconds.toDouble())

    fun toJson(): JsonObject =
        buildJsonObject {
            put("id", id.toString())
            put("durationSeconds", durationSeconds)
            put("endsAt", endsAt.toString())
            put("title", title)
            put("body", body)
        }

    companion object {
        private const val NANOS_PER_SECOND = 1_000_000_000.0
        private const val MAX_STEP_SECONDS = RecipeDuration.MAX_MINUTES * 60

        fun fromJson(json: JsonObject): RecipeStepTimer? =
            runCatching {
                val duration =
                    (json["durationSeconds"] as? JsonPrimitive)
                        ?.intOrNull
                        ?.takeIf { it in 1..MAX_STEP_SECONDS } ?: return null
                RecipeStepTimer(
                    UUID.fromString(json.text("id")),
                    duration,
                    Instant.parse(json.text("endsAt")),
                    json.text("title"),
                    json.text("body"),
                )
            }.getOrNull()

        fun start(
            durationSeconds: Int,
            now: Instant,
        ): RecipeStepTimer =
            RecipeStepTimer(UUID.randomUUID(), durationSeconds, now.plusSeconds(durationSeconds.toLong()))

        fun isDue(
            id: UUID,
            current: RecipeStepTimer?,
            now: Instant,
        ): Boolean = current?.id == id && current.endsAt <= now
    }
}
