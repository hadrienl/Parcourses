package fr.parcourses.app

import fr.parcourses.core.model.RecipeDuration
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.util.UUID
import kotlin.math.ceil

/** Durée du minuteur d'une étape ; règles et vecteurs : `shared/test-vectors/recipe-times/005-step-duration.json`. */
internal object RecipeStepDuration {
    private val structured =
        Regex("""PT(?:[0-9]+(?:\.[0-9]+)?H)?(?:[0-9]+(?:\.[0-9]+)?M)?(?:[0-9]+(?:\.[0-9]+)?S)?""")

    // Nombre collé à l'unité d'avant : « 1h30min » se lit « 1h 30min ».
    private val glued = Regex("""([0-9]\h*(?:h|min))(?=[0-9])""")
    private val token =
        Regex("""(?<![\p{L}\p{N}.,+−-])([0-9]+)\h*(heures?|h|minutes?|mins?|secondes?|secs?|s)(?![\p{L}\p{N}])""")

    // Avant la durée : fourchette (« 5 à »), heure d'horloge (« à », « vers »), durée en lettres (« une heure et »).
    private val misleadingPrefix =
        Regex(
            """(?:[0-9]\h*(?:à|a|et|ou|[-–—−/])|(?:^|[^\p{L}])(?:à|vers)|""" +
                """\p{L}\h*(?:heures?|minutes?)(?:\h*et)?)\h*$""",
        )

    // Ce qui fait d'un nombre une température ou une quantité, pas une durée.
    private const val QUANTITY =
        """(?:[°º%×]|(?:x|fois|kg|g|mg|grammes?|ml|cl|dl|l|cm|mm|degr[ée]s?|c|f)(?!\p{L}))"""
    private const val NOT_QUANTITY =
        """(?![0-9]+(?:[.,][0-9]+)?(?:\h*(?:à|a|ou|[-–—−/])\h*[0-9]+)?\h*$QUANTITY)"""

    // Minutes en lettres : « 1 heure trente ».
    private const val MINUTE_WORDS = "cinq|dix|quinze|vingt|trente|quarante|cinquante"
    private const val NUMBER_WORDS =
        "deux|trois|quatre|six|sept|huit|neuf|onze|douze|treize|quatorze|seize|soixante|$MINUTE_WORDS"

    // « 30 » de « 1 h 30 » : deux chiffres, au plus 59, sans unité étrangère derrière.
    private val trailingPart =
        Regex("""^\h*([0-5][0-9])(?![\p{L}\p{N}])(?![.,][0-9])(?!\h*(?:[/½¼¾]|$QUANTITY))""")

    // Après la durée, ce qui la prolonge ou en fait une fourchette.
    private val unreadSuffix =
        Regex(
            listOf(
                // « 1 h 5 », « 10 min - 15 », « 1 h et 30 »
                """\h*(?:[0-9½¼¾⅓⅔⅛]|[-–—−/+]\h*[0-9]|et\h*[0-9½¼¾])""",
                // « 1 h. 30 », mais pas « 10 min. 30 g de beurre »
                """\h*\.\h*$NOT_QUANTITY(?:[0-5][0-9](?![0-9])|[0-9]/[0-9]|[½¼¾⅓⅔⅛])""",
                // « 10 min (15 au four) »
                """(?:\h*\.)?\h*\(\h*(?:[-–—−/+]\h*)?$NOT_QUANTITY[0-9]""",
                // « 10 min à 12 », « 10 min (ou 15) », mais pas « 45 min à 180 °C »
                """(?:\h*[.,(])*\h*(?:(?:jusqu['’])?à|a|ou|voire|puis)\h*""" +
                    """(?:$NOT_QUANTITY[0-9½¼¾]|(?:$NUMBER_WORDS)(?!\p{L}))""",
                // « 1 heure trente », « 1 h et demie »
                """(?:\h*\.)?\h*(?:et\h*)?""" +
                    """(?:$MINUTE_WORDS|moins|demie?|(?:un\h+)?quart|trois(?:\h|-)+quarts)(?!\p{L})""",
            ).joinToString("|", "^(?:", ")"),
        )
    private const val UNITS = "HMS"

    /** [timeRequired] positif prime ; sinon une seule durée explicite de [text], ou `null` dès qu'un doute subsiste. */
    fun seconds(
        timeRequired: String?,
        text: String,
    ): Int? {
        val explicit = timeRequired?.takeIf(structured::matches)?.let(RecipeDuration::seconds)
        return if (explicit != null && explicit > 0) ceil(explicit).toInt() else textSeconds(text)
    }

    private fun textSeconds(text: String): Int? {
        val lower = text.lowercase().replace(glued, "$1 ")
        val matches = token.findAll(lower).toList()
        if (matches.isEmpty() || !isSingleDuration(lower, matches)) return null
        val rest = lower.substring(matches.last().range.last + 1)
        val lastUnit = unit(matches.last())
        val part = if (lastUnit < UNITS.lastIndex) trailingPart.find(rest) else null
        val iso =
            matches.joinToString("", "PT") { it.groupValues[1] + UNITS[unit(it)] } +
                part?.let { it.groupValues[1] + UNITS[lastUnit + 1] }.orEmpty()
        return iso
            .takeUnless { unreadSuffix.containsMatchIn(rest.substring(part?.value?.length ?: 0)) }
            ?.let(RecipeDuration::seconds)
            ?.takeIf { it > 0 }
            ?.toInt()
    }

    /** Unités contiguës, de la plus grande à la plus petite, sans fourchette ni heure d'horloge devant. */
    private fun isSingleDuration(
        text: String,
        matches: List<MatchResult>,
    ): Boolean =
        !misleadingPrefix.containsMatchIn(text.substring(0, matches.first().range.first)) &&
            matches.zipWithNext().all { (left, right) ->
                unit(left) < unit(right) &&
                    text.substring(left.range.last + 1, right.range.first).all(Char::isWhitespace)
            }

    private fun unit(match: MatchResult): Int = UNITS.indexOf(match.groupValues[2].first().uppercaseChar())
}

/** Échéance locale. Une instance identifie une seule mise en route. */
internal data class RecipeStepTimer(
    val id: UUID,
    val durationSeconds: Int,
    val endsAt: Instant,
    val title: String = "",
    val body: String = "",
    /** Texte de l'étape au lancement : le minuteur survit à une recette modifiée s'il n'a pas changé. */
    val step: String = "",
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
            put("step", step)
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
                    json.text("step"),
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

/**
 * Minuteur arrêté parce que l'étape a changé, ou que la recette est partie ([removed]) : du menu, ou des favoris si le
 * minuteur venait d'une copie ([favorite], #325). Annoncé à l'écran.
 */
internal data class RecipeStoppedTimer(
    val id: UUID,
    val recipe: String,
    val stepNumber: Int,
    val removed: Boolean,
    val favorite: Boolean = false,
)
