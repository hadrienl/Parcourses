package fr.parcourses.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import fr.parcourses.core.designsystem.KitchenColors
import fr.parcourses.core.designsystem.KitchenPalette
import fr.parcourses.core.designsystem.MonthlyLook
import fr.parcourses.core.designsystem.kitchenColors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.ZoneId

/** Couleurs du mois (#285) : vecteurs de `shared/test-vectors/monthly-theme/`, communs avec iOS. */
class MonthlyLookVectorTest {
    private val vectors =
        File(
            requireNotNull(System.getProperty("parcourses.monthlyThemeVectors")) {
                "parcourses.monthlyThemeVectors absent"
            },
        ).listFiles()
            .orEmpty()
            .filter { it.extension == "json" }
            .map { Json.parseToJsonElement(it.readText()).jsonObject }
            .associateBy { it.text("function") }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    private fun cases(function: String) =
        vectors
            .getValue(function)
            .getValue("cases")
            .jsonArray
            .map { it.jsonObject }
            .also { assertTrue(function, it.isNotEmpty()) }

    private val JsonObject.input get() = getValue("input").jsonObject

    @Test
    fun everyVectorFunctionIsKnown() {
        assertEquals(setOf("palettes", "easter", "look"), vectors.keys)
        vectors.values.forEach { assertEquals(1, it.getValue("format_version").jsonPrimitive.int) }
    }

    @Test
    fun palettesMatchTheSharedValues() {
        assertEquals(KitchenPalette.entries.map { it.id }, cases("palettes").map { it.input.text("palette") })
        cases("palettes").forEach { case ->
            val palette = KitchenPalette.entries.single { it.id == case.input.text("palette") }
            val expected = case.getValue("expected").jsonObject
            assertEquals(tokens.keys, expected.keys)
            tokens.forEach { (name, token) ->
                val value = expected.getValue(name).jsonObject
                val light = value.text("light")
                val dark = value.text("dark")
                val where = "${palette.id}, $name"
                assertEquals(where, light, hex(token(kitchenColors(dark = false, palette = palette))))
                assertEquals(where, dark, hex(token(kitchenColors(dark = true, palette = palette))))
                assertEquals(
                    where,
                    value["light_high"]?.jsonPrimitive?.content ?: light,
                    hex(token(kitchenColors(dark = false, highContrast = true, palette = palette))),
                )
                assertEquals(
                    where,
                    value["dark_high"]?.jsonPrimitive?.content ?: dark,
                    hex(token(kitchenColors(dark = true, highContrast = true, palette = palette))),
                )
            }
        }
    }

    @Test
    fun easterFallsOnTheRightSunday() =
        cases("easter").forEach { case ->
            val year =
                case.input
                    .getValue("year")
                    .jsonPrimitive.int
            assertEquals(case.text("expected"), MonthlyLook.easter(year).toString())
        }

    @Test
    fun theLookFollowsTheDayInThePhoneTimeZone() =
        cases("look").forEach { case ->
            val zone = ZoneId.of(case.input.text("time_zone"))
            val date = Instant.parse(case.input.text("instant")).atZone(zone).toLocalDate()
            val enabled =
                case.input
                    .getValue("enabled")
                    .jsonPrimitive.boolean
            val look = MonthlyLook.on(date, enabled)
            val expected = case.getValue("expected").jsonObject
            assertEquals(case.text("name"), expected.text("palette"), look.palette.id)
            assertEquals(
                case.text("name"),
                expected.getValue("celebration").jsonPrimitive.contentOrNull,
                look.celebration?.id,
            )
        }

    private fun hex(color: Color) = "#%06X".format(color.toArgb() and 0xFFFFFF)

    private val tokens: Map<String, (KitchenColors) -> Color> =
        mapOf(
            "canvas" to { it.canvas },
            "card" to { it.card },
            "band" to { it.band },
            "divider" to { it.divider },
            "photoBackdrop" to { it.photoBackdrop },
            "accent" to { it.accent },
            "onAccent" to { it.onAccent },
            "accentContainer" to { it.accentContainer },
            "onAccentContainer" to { it.onAccentContainer },
        )
}
