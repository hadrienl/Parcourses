package fr.parcourses.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Jetons de l'ambiance « cuisine », direction A « Marché » (#202), tirés de `design/202-tokens-proposition.json`
// (`kitchen.*`). Mêmes noms et mêmes valeurs que `Kitchen` d'iOS (`KitchenTokens.swift`), Android #226.

/**
 * Couleurs `kitchen.color.marche` : claires, sombres, et variantes Contraste augmenté (ajoutées par le lot 2 d'iOS :
 * texte secondaire et accent à 7:1 au moins, traits à 3:1).
 */
@Immutable
data class KitchenColors(
    /** Fond des écrans. */
    val canvas: Color,
    /** Fond des cartes. */
    val card: Color,
    /** 14,6:1 sur `canvas` en clair, 15,6:1 en sombre. */
    val ink: Color,
    /** Texte secondaire : 6,1:1 sur `canvas` en clair (9,1:1 en contraste augmenté), 8,3:1 sur `card` en sombre. */
    val inkMuted: Color,
    /** Tomate : 5,2:1 sur `canvas` en clair (7,6:1 en contraste augmenté), 7,5:1 sur `card` en sombre. */
    val accent: Color,
    val onAccent: Color,
    /** Herbe : coche, progression. */
    val herb: Color,
    val onHerb: Color,
    val accentContainer: Color,
    val onAccentContainer: Color,
    val herbContainer: Color,
    val onHerbContainer: Color,
    val saffronContainer: Color,
    val onSaffronContainer: Color,
    /** Contours de contrôles : 3,7:1 au moins. */
    val outline: Color,
    /** Filets décoratifs ; en contraste augmenté, 3:1 au moins pour se voir. */
    val divider: Color,
    /** Bandeaux et emplacements de photo vides. */
    val band: Color,
    /** Fond mesuré des photos de #182 (en sombre : carreau tamisé). */
    val photoBackdrop: Color,
)

/** Valeurs `kitchen.color.marche`, identiques à `Kitchen` d'iOS. [palette] : fonds, filets et accent du mois (#285). */
fun kitchenColors(
    dark: Boolean,
    highContrast: Boolean = false,
    palette: KitchenPalette = KitchenPalette.Base,
): KitchenColors {
    val shades = if (dark) palette.dark else palette.light

    fun color(
        light: Long,
        night: Long,
        lightHigh: Long = light,
        nightHigh: Long = night,
    ): Color =
        Color(
            when {
                dark && highContrast -> nightHigh
                dark -> night
                highContrast -> lightHigh
                else -> light
            },
        )
    return KitchenColors(
        canvas = Color(shades.canvas),
        card = Color(shades.card),
        ink = color(light = 0xFF2A1F17, night = 0xFFF7EDE2, lightHigh = 0xFF1A120C, nightHigh = 0xFFFFF8F0),
        inkMuted = color(light = 0xFF6B5849, night = 0xFFC9B7A6, lightHigh = 0xFF4F3F33, nightHigh = 0xFFDCCDBF),
        accent = Color(if (highContrast && !dark) palette.accentHigh else shades.accent),
        onAccent = Color(shades.onAccent),
        herb = color(light = 0xFF2F6B3A, night = 0xFF93D3A0, lightHigh = 0xFF245530),
        onHerb = color(light = 0xFFFFFFFF, night = 0xFF10301A),
        accentContainer = Color(shades.accentContainer),
        onAccentContainer = Color(shades.onAccentContainer),
        herbContainer = color(light = 0xFFDCEBD3, night = 0xFF1F3B27),
        onHerbContainer = color(light = 0xFF1E4A27, night = 0xFFC5ECCB),
        saffronContainer = color(light = 0xFFFCE6B4, night = 0xFF4A3612),
        onSaffronContainer = color(light = 0xFF6A4300, night = 0xFFFCE2A8),
        outline = color(light = 0xFF8F7B69, night = 0xFF9C8A7A, lightHigh = 0xFF6B5849, nightHigh = 0xFFB3A190),
        divider =
            color(
                light = palette.light.divider,
                night = palette.dark.divider,
                lightHigh = 0xFF8F7B69,
                nightHigh = 0xFF9C8A7A,
            ),
        band = Color(shades.band),
        photoBackdrop = Color(shades.photoBackdrop),
    )
}

internal val LocalKitchenColors = staticCompositionLocalOf { kitchenColors(dark = false) }

/** Accès aux jetons de la cuisine, dans un [KitchenTheme]. */
object Kitchen {
    val colors: KitchenColors
        @Composable @ReadOnlyComposable
        get() = LocalKitchenColors.current

    /** Thème sombre : vignettes tamisées, bandeaux sombres. */
    val isDark: Boolean
        @Composable @ReadOnlyComposable
        get() = LocalTicketDarkTheme.current

    /** Rayons `kitchen.radius.marche` ; puces et boutons sont des capsules. */
    object Radius {
        val card = 20.dp
        val photo = 14.dp
    }

    /** Tailles `kitchen.size` et `kitchen.photo`. */
    object Metrics {
        /** Vignette du plat de la carte « Aujourd'hui » (`photo.tonight`). */
        val tonight = 96.dp

        /** Pastille d'un jour de la bande de la semaine (`photo.weekStrip`). */
        val weekStrip = 24.dp

        /** 48 dp : cible tactile d'Android (44 pt sur iOS). */
        val weekDayMinWidth = 48.dp
        val weekDayMinHeight = 72.dp

        /** Illustration de l'en-tête d'accueil (`illustration.size.home`). */
        val homeIllustration = 104.dp
        val progressHeight = 8.dp

        /** Vignette d'une carte de plat des menus (`photo.dishCard`), qui suit le texte jusqu'à `dishCardMax`. */
        val dishCard = 58.dp
        val dishCardMax = 88.dp

        /** Bandeau photo d'une carte de la vue jour (`photo.dayCard.bandHeight`). */
        val dayBand = 118.dp

        /** Vignette posée en carreau sur le bandeau, en sombre (iOS : `dayBand` moins `spaceS`). */
        val dayBandTile = 106.dp

        /** Illustrations `freeEvening` et `emptyCalendar` (`illustration.size`). */
        val freeEvening = 40.dp
        val emptyCalendar = 200.dp

        /** Vignette composée de l'en-tête de recette, dans son bandeau (`photo.recipeHeader`). */
        val recipeHeader = 150.dp

        /** Case d'un ingrédient et numéro d'une étape, qui suivent le texte jusqu'à `checkBoxMax`. */
        val checkBox = 28.dp
        val stepNumber = 32.dp
        val checkBoxMax = 48.dp

        /** Anneau de progression d'un en-tête de section de la recette. */
        val progressRing = 22.dp

        /** Illustration de la fin de recette (`illustration.size.recipeDone`). */
        val recipeDone = 220.dp

        /** Grand numéro de la vue jour (`type.dayNumber`). */
        val dayNumber = 56.sp
    }

    /**
     * Typographie `kitchen.type`. Tailles en `sp` (échelle de police du système, jusqu'à 200 %), titres très gras.
     * Android n'a pas de SF Pro Rounded : la police du système, en graisses fortes, tient le même rôle.
     */
    object Type {
        private val family = FontFamily.SansSerif

        /** « Bonsoir », au-dessus de la date. */
        val greeting =
            TextStyle(fontFamily = family, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp)

        /** Date du jour, en tête de l'accueil. */
        val dateTitle =
            TextStyle(fontFamily = family, fontWeight = FontWeight.ExtraBold, fontSize = 32.sp, lineHeight = 38.sp)

        /** Titre de section (« Cette semaine »). */
        val sectionTitle =
            TextStyle(fontFamily = family, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, lineHeight = 25.sp)

        /** Nom du plat de la carte « Aujourd'hui ». */
        val tonightTitle =
            TextStyle(fontFamily = family, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, lineHeight = 28.sp)
        val dishName =
            TextStyle(fontFamily = family, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp)

        /** Surtitre en capitales (« AUJOURD'HUI »), à l'accent. */
        val kicker =
            TextStyle(
                fontFamily = family,
                fontWeight = FontWeight.Black,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                letterSpacing = 0.3.sp,
            )
        val meta = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 20.sp)
        val chip = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold, fontSize = 13.sp, lineHeight = 18.sp)

        /** Titre d'un jour dans l'écran Menus (« Mercredi 10 »). */
        val dayTitle =
            TextStyle(fontFamily = family, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, lineHeight = 22.sp)

        /** Titre d'écran (« Cette semaine », état vide). */
        val screenTitle =
            TextStyle(fontFamily = family, fontWeight = FontWeight.ExtraBold, fontSize = 28.sp, lineHeight = 34.sp)

        /** Titre de la recette, sous son bandeau (`type.recipeTitle`). */
        val recipeTitle = screenTitle

        /** Ingrédients et étapes de la recette : lus à bout de bras. */
        val body = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal, fontSize = 17.sp, lineHeight = 24.sp)

        /** Libellé d'un bouton de la cuisine. */
        val button = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold, fontSize = 17.sp, lineHeight = 22.sp)
    }
}

/**
 * Ambiance cuisine : jetons [Kitchen], et palette Material Marché (celle des listes, #213) pour les composants
 * système. Aucun jeton du ticket n'est changé hors de ce conteneur.
 */
@Composable
fun KitchenTheme(
    darkTheme: Boolean = LocalTicketDarkTheme.current,
    content: @Composable () -> Unit,
) {
    val highContrast = Ticket.accessibility.highContrast
    // Mémorisées : une valeur neuve à chaque recomposition invaliderait tout le sous-arbre (local statique).
    val palette = LocalMonthlyLook.current.palette
    val colors = remember(darkTheme, highContrast, palette) { kitchenColors(darkTheme, highContrast, palette) }
    ListSurface(theme = ListSurfaceTheme.Market, darkTheme = darkTheme) {
        CompositionLocalProvider(LocalKitchenColors provides colors, content = content)
    }
}
