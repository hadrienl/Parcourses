package fr.parcourses.feature.lists

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.moderation.ContentReportErrorKind
import fr.parcourses.core.data.moderation.ModerationOutcome
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Vecteur `002` (#173) vu par les écrans : chaque issue ([ModerationOutcome]) et chaque type d'erreur, avec ou sans
 * blocage, passe par [moderationOutcomeText], la fonction des Snackbars, et doit donner le texte de sa clé.
 */
@RunWith(AndroidJUnit4::class)
class ModerationOutcomeTextTest {
    @get:Rule
    val rule = createComposeRule()

    /** Cas du vecteur : `input` (`key`, `args`) et `expected`. */
    private val cases: List<JSONObject> =
        File(requireNotNull(System.getProperty("parcourses.moderationVectors")), "002-moderation-text.json")
            .readText()
            .let { JSONObject(it).getJSONArray("cases") }
            .let { array -> (0 until array.length()).map { array.getJSONObject(it) } }

    private fun JSONObject.text(key: String): String? = optString(key).takeIf { has(key) && !isNull(key) }

    /** Issue de l'écran pour un cas du vecteur ; plusieurs issues partagent parfois la même clé. */
    private fun outcomes(case: JSONObject): List<ModerationOutcome> {
        val input = case.getJSONObject("input")
        val args = input.optJSONObject("args") ?: JSONObject()
        val name = args.text("name")
        val leftList = args.text("leftList")
        return when (input.text("key")) {
            "reported" -> listOf(ModerationOutcome.Reported)
            "productReported" -> listOf(ModerationOutcome.ProductReported(args.text("label").orEmpty()))
            "blocked" -> listOf(ModerationOutcome.Blocked(name, leftList))
            "reportedAndBlocked" -> listOf(ModerationOutcome.ReportedAndBlocked(name, leftList))
            "reportLimitError" -> failures(ContentReportErrorKind.ReportLimit, false, true)
            "offlineError" -> failures(ContentReportErrorKind.Offline, false, true)
            "reportFailedError" -> notFoundOrUnknown(block = false)
            "blockFailedError" -> notFoundOrUnknown(block = true)
            else -> emptyList()
        }
    }

    private fun failures(
        kind: ContentReportErrorKind,
        vararg block: Boolean,
    ) = block.map { ModerationOutcome.Failed(kind, it) }

    private fun notFoundOrUnknown(block: Boolean) =
        listOf(
            ContentReportErrorKind.NotFound,
            ContentReportErrorKind.Unknown,
        ).map { ModerationOutcome.Failed(it, block) }

    @Test
    fun everyOutcomeShowsTheTextOfTheVector() {
        val expected = cases.flatMap { case -> outcomes(case).map { it to case.text("expected").orEmpty() } }
        val shown = mutableMapOf<ModerationOutcome, String>()
        rule.setContent { expected.forEach { (outcome, _) -> shown[outcome] = moderationOutcomeText(outcome) } }
        rule.waitForIdle()

        expected.forEach { (outcome, text) ->
            assertEquals(outcome.toString(), text.replace('’', '\''), shown.getValue(outcome).replace('’', '\''))
        }
        // Tous les types d'erreur, avec et sans blocage, sont couverts.
        val failures = expected.map { it.first }.filterIsInstance<ModerationOutcome.Failed>().toSet()
        assertEquals(ContentReportErrorKind.entries.size * 2, failures.size)
    }
}
