package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.moderation.ModerationDecisions
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import fr.parcourses.feature.lists.R as ListsR

/**
 * Vecteurs de `shared/test-vectors/moderation/` (#173), relus depuis le dépôt comme sur iOS : tous les fichiers sont
 * lus, une fonction inconnue fait échouer le test. `moderationText` compare les chaînes affichées par l'app (ressources
 * de `:feature:lists` et de l'app), l'apostrophe ’ remplacée par ' des deux côtés.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ModerationVectorTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private val dir =
        File(requireNotNull(System.getProperty("parcourses.moderationVectors")) { "parcourses.moderationVectors" })

    private val vectors: List<JsonObject> =
        dir
            .listFiles { f -> f.extension == "json" }
            .orEmpty()
            .sortedBy { it.name }
            .map { Json.parseToJsonElement(it.readText()).jsonObject }

    private fun JsonObject.optional(key: String): String? =
        get(key)?.takeUnless { it is JsonNull }?.jsonPrimitive?.content

    private fun string(
        id: Int,
        vararg args: Any,
    ): String = context.getString(id, *args)

    /** Texte affiché pour une clé du vecteur `002`, construit comme dans les écrans. */
    @Suppress("CyclomaticComplexMethod")
    private fun moderationText(
        key: String,
        args: JsonObject,
    ): String {
        val name = args.optional("name").orEmpty()
        val label = args.optional("label").orEmpty()
        val blocked = {
            args.optional("leftList")?.let { string(ListsR.string.mod_blocked_left, name, it) }
                ?: string(ListsR.string.mod_blocked, name)
        }
        return when (key) {
            "reportInvitationMenu" -> {
                string(ListsR.string.mod_report_invitation_menu)
            }

            "reportMemberMenu" -> {
                string(ListsR.string.mod_report_member_menu, name)
            }

            "reportListMenu" -> {
                string(ListsR.string.mod_report_list_menu)
            }

            "reportCalendarMenu" -> {
                string(ListsR.string.mod_report_calendar_menu)
            }

            "reportProductMenu" -> {
                string(ListsR.string.mod_report_product_menu, label)
            }

            "blockMenu" -> {
                string(ListsR.string.mod_block_menu, name)
            }

            "reportTitle" -> {
                when (val kind = args.optional("kind")) {
                    "list" -> string(ListsR.string.mod_report_title_list, name)
                    "calendar" -> string(ListsR.string.mod_report_title_calendar, name)
                    "member" -> string(ListsR.string.mod_report_title_member, name)
                    "invitation" -> string(ListsR.string.mod_report_title_invitation)
                    "product" -> string(ListsR.string.mod_report_product_title, name)
                    else -> error("type inconnu : $kind")
                }
            }

            "reportMessage" -> {
                string(ListsR.string.mod_report_message)
            }

            "productReportMessage" -> {
                string(ListsR.string.mod_report_product_message)
            }

            "reportButton" -> {
                string(ListsR.string.mod_report)
            }

            "reportAndBlockButton" -> {
                string(ListsR.string.mod_report_and_block, name)
            }

            "blockButton" -> {
                string(ListsR.string.mod_block)
            }

            "cancelButton" -> {
                string(ListsR.string.common_cancel)
            }

            "blockTitle" -> {
                string(ListsR.string.mod_block_title, name)
            }

            "blockMessage" -> {
                string(ListsR.string.mod_block_message, name)
            }

            "reported" -> {
                string(ListsR.string.mod_reported)
            }

            "productReported" -> {
                string(ListsR.string.mod_product_reported, label)
            }

            "blocked" -> {
                blocked()
            }

            "reportedAndBlocked" -> {
                string(ListsR.string.mod_reported_and_blocked, blocked())
            }

            "reportLimitError" -> {
                string(ListsR.string.mod_err_limit)
            }

            "offlineError" -> {
                string(ListsR.string.mod_err_offline)
            }

            "reportFailedError" -> {
                string(ListsR.string.mod_err_failed)
            }

            "blockFailedError" -> {
                string(ListsR.string.mod_err_block_failed)
            }

            "goneError" -> {
                string(ListsR.string.mod_err_gone)
            }

            "contactTitle" -> {
                string(R.string.about_contact_title)
            }

            "contactBody" -> {
                string(R.string.about_contact_body)
            }

            "rulesLink" -> {
                string(R.string.about_rules)
            }

            "rulesNotice" -> {
                string(ListsR.string.mod_rules_note)
            }

            else -> {
                error("texte inconnu : $key")
            }
        }
    }

    private fun apostrophes(text: String) = text.replace('’', '\'')

    @Test
    fun everyVectorPasses() {
        assertTrue("vecteurs introuvables dans $dir", vectors.isNotEmpty())
        var cases = 0
        for (vector in vectors) {
            val function = vector.getValue("function").jsonPrimitive.content
            for (case in vector.getValue("cases").jsonArray.map { it.jsonObject }) {
                val input = case.getValue("input").jsonObject
                val expected = case.getValue("expected").jsonPrimitive.content
                val actual =
                    when (function) {
                        "reportErrorKind" -> {
                            ModerationDecisions.reportErrorKind(input.optional("error")).wireName
                        }

                        "moderationText" -> {
                            val args = input["args"]?.jsonObject ?: JsonObject(emptyMap())
                            moderationText(input.getValue("key").jsonPrimitive.content, args)
                        }

                        else -> {
                            error("fonction inconnue : $function")
                        }
                    }
                val name = "${vector.getValue(
                    "id",
                ).jsonPrimitive.content} : ${case.getValue("name").jsonPrimitive.content}"
                assertEquals(name, apostrophes(expected), apostrophes(actual))
                cases++
            }
        }
        assertTrue(cases > 0)
    }
}
