package fr.parcourses.core.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import java.time.LocalDate
import java.time.Month

/** Accessoire posé sur le panier autour d'une fête (#285). Noël fait partie du panier de décembre. */
enum class Celebration(
    /** Nom commun avec iOS et les vecteurs. */
    val id: String,
    internal val accessory: KitchenIllustrations,
) {
    Epiphany("epiphany", KitchenIllustrations.BasketEpiphany),
    Valentine("valentine", KitchenIllustrations.BasketValentine),
    Easter("easter", KitchenIllustrations.BasketEaster),
    BastilleDay("bastille_day", KitchenIllustrations.BasketBastilleDay),
    Halloween("halloween", KitchenIllustrations.BasketHalloween),
}

/**
 * Habillage d'un jour (#285) : palette et panier du mois, et accessoire de fête. Mêmes règles qu'iOS, vérifiées par
 * `shared/test-vectors/monthly-theme/`.
 */
@Immutable
data class MonthlyLook(
    val palette: KitchenPalette,
    val celebration: Celebration? = null,
) {
    companion object {
        /** Couleurs et panier d'origine : réglage éteint, tests. */
        val Base = MonthlyLook(KitchenPalette.Base)

        /** [date] : jour du téléphone, dans son fuseau. */
        fun on(
            date: LocalDate,
            enabled: Boolean = true,
        ): MonthlyLook = if (enabled) MonthlyLook(KitchenPalette.of(date.monthValue), celebration(date)) else Base

        @Suppress("MagicNumber") // Dates des fêtes, tableau de la conception.
        private fun celebration(date: LocalDate): Celebration? {
            val day = date.dayOfMonth
            return when (date.month) {
                Month.JANUARY -> Celebration.Epiphany.takeIf { day <= 8 }
                Month.FEBRUARY -> Celebration.Valentine.takeIf { day in 7..14 }
                Month.MARCH, Month.APRIL -> Celebration.Easter.takeIf { isAroundEaster(date) }
                Month.JULY -> Celebration.BastilleDay.takeIf { day in 7..14 }
                Month.OCTOBER -> Celebration.Halloween.takeIf { day >= 24 }
                else -> null
            }
        }

        /** Des 7 jours avant Pâques au lundi de Pâques. */
        private fun isAroundEaster(date: LocalDate): Boolean {
            val sunday = easter(date.year)
            return date in sunday.minusWeeks(1)..sunday.plusDays(1)
        }

        /** Dimanche de Pâques grégorien (algorithme de Meeus). */
        @Suppress("MagicNumber") // Constantes de la formule.
        fun easter(year: Int): LocalDate {
            val a = year % 19
            val b = year / 100
            val c = year % 100
            val g = (b - (b + 8) / 25 + 1) / 3
            val h = (19 * a + b - b / 4 - g + 15) % 30
            val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
            val m = (a + 11 * h + 22 * l) / 451
            val n = h + l - 7 * m + 114
            return LocalDate.of(year, n / 31, n % 31 + 1)
        }
    }
}

/** Habillage en cours, donné par [ParcoursesTheme]. Celui d'origine par défaut : rien ne dépend de la date en test. */
internal val LocalMonthlyLook = staticCompositionLocalOf { MonthlyLook.Base }

/**
 * Panier de l'accueil et de la vue d'un jour (#285) : contenu du mois, et accessoire autour d'une fête, posé dessus
 * dans le même cadre. Décoratif. Un seul composant : l'en-tête de l'accueil ne mesure que son dernier enfant.
 */
@Composable
fun KitchenBasket(modifier: Modifier = Modifier) {
    val look = LocalMonthlyLook.current
    Box(modifier) {
        KitchenIllustration(look.palette.basket, Modifier.fillMaxWidth())
        look.celebration?.let { KitchenIllustration(it.accessory, Modifier.matchParentSize()) }
    }
}
