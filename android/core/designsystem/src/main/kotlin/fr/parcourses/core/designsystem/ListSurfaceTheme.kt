package fr.parcourses.core.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp

/** Portée #213 : le ticket reste le défaut des autres écrans et des notifications. */
enum class ListSurfaceTheme { Ticket, Market }

internal val LocalListSurfaceTheme = staticCompositionLocalOf { ListSurfaceTheme.Ticket }
internal val LocalListSurfaceTypography = staticCompositionLocalOf { ListSurfaceTypography() }

/** Styles à métriques conservées ; les compteurs Marché utilisent des chiffres tabulaires. */
@Immutable
data class ListSurfaceTypography(
    val title: TextStyle = TicketType.title,
    val total: TextStyle = TicketType.total,
    val item: TextStyle = TicketType.item,
    val itemNext: TextStyle = TicketType.itemNext,
    val aisle: TextStyle = TicketType.aisle,
    val meta: TextStyle = TicketType.meta,
    val quantity: TextStyle = TicketType.quantity,
)

private val MarketTypography =
    ListSurfaceTypography(
        title = TicketType.title.copy(fontFamily = FontFamily.SansSerif, letterSpacing = 0.sp),
        total =
            TicketType.total.copy(
                fontFamily = FontFamily.SansSerif,
                letterSpacing = 0.sp,
                fontFeatureSettings = "tnum",
            ),
        item = TicketType.item.copy(fontFamily = FontFamily.SansSerif),
        itemNext = TicketType.itemNext.copy(fontFamily = FontFamily.SansSerif),
        aisle = TicketType.aisle.copy(fontFamily = FontFamily.SansSerif, letterSpacing = 0.8.sp),
        meta = TicketType.meta.copy(fontFamily = FontFamily.SansSerif),
        quantity = TicketType.quantity.copy(fontFamily = FontFamily.SansSerif),
    )

/**
 * Typographie Material de Marché : graisses du ticket conservées (titres et totaux forts, comme `.heavy` sur iOS),
 * police proportionnelle du système à la place du mono.
 */
private val MarketMaterialTypography: Typography =
    ParcoursesTypography.run {
        copy(
            displayLarge = displayLarge.copy(fontFamily = FontFamily.SansSerif),
            displayMedium = displayMedium.copy(fontFamily = FontFamily.SansSerif),
            displaySmall = displaySmall.copy(fontFamily = FontFamily.SansSerif),
            headlineLarge = headlineLarge.copy(fontFamily = FontFamily.SansSerif),
            headlineMedium = headlineMedium.copy(fontFamily = FontFamily.SansSerif),
            headlineSmall = headlineSmall.copy(fontFamily = FontFamily.SansSerif),
            titleLarge = titleLarge.copy(fontFamily = FontFamily.SansSerif),
            titleMedium = titleMedium.copy(fontFamily = FontFamily.SansSerif),
            titleSmall = titleSmall.copy(fontFamily = FontFamily.SansSerif),
            bodyLarge = bodyLarge.copy(fontFamily = FontFamily.SansSerif),
            bodyMedium = bodyMedium.copy(fontFamily = FontFamily.SansSerif),
            bodySmall = bodySmall.copy(fontFamily = FontFamily.SansSerif),
        )
    }

val Ticket.type: ListSurfaceTypography
    @Composable @ReadOnlyComposable
    get() = LocalListSurfaceTypography.current

val Ticket.checkFill: Color
    @Composable @ReadOnlyComposable
    get() =
        if (LocalListSurfaceTheme.current ==
            ListSurfaceTheme.Market
        ) {
            colors.thread
        } else {
            colors.ink
        }

val Ticket.onCheck: Color
    @Composable @ReadOnlyComposable
    get() =
        if (LocalListSurfaceTheme.current == ListSurfaceTheme.Market) {
            if (LocalTicketDarkTheme.current) Color(0xFF10301A) else Color.White
        } else {
            colors.paper
        }

/** Couleurs de [kitchenColors] au format des listes, variantes de contraste augmenté comprises. */
internal fun marketListColors(
    dark: Boolean,
    highContrast: Boolean,
    palette: KitchenPalette = KitchenPalette.Base,
): TicketColors {
    val base = if (dark) DarkTicketColors else LightTicketColors
    val kitchen = kitchenColors(dark, highContrast, palette)
    return base.copy(
        desk = kitchen.canvas,
        paper = kitchen.canvas,
        paperEdge = kitchen.band,
        ink = kitchen.ink,
        inkMuted = kitchen.inkMuted,
        accent = kitchen.accent,
        onAccent = kitchen.onAccent,
        thread = kitchen.herb,
        threadIdle = kitchen.divider,
        threadIdleHighContrast = kitchenColors(dark, highContrast = true, palette).divider,
        checked = kitchen.inkMuted,
        // « Annuler » sur fond inversé : l'accent du même mois dans l'autre mode.
        inverseAccent = kitchenColors(!dark, palette = palette).accent,
        caution = kitchen.onSaffronContainer,
        cautionFill = kitchen.saffronContainer,
        accentFill = kitchen.accentContainer,
    )
}

/** Conteneur local : aucune navigation, aucun modèle ou état de visite n'est créé ici. */
@Composable
fun ListSurface(
    theme: ListSurfaceTheme = ListSurfaceTheme.Market,
    darkTheme: Boolean = LocalTicketDarkTheme.current,
    content: @Composable () -> Unit,
) {
    val accessibility = Ticket.accessibility
    val market = theme == ListSurfaceTheme.Market
    val palette = LocalMonthlyLook.current.palette
    val colors =
        remember(market, darkTheme, accessibility.highContrast, palette) {
            if (market) {
                marketListColors(darkTheme, accessibility.highContrast, palette)
            } else if (darkTheme) {
                DarkTicketColors
            } else {
                LightTicketColors
            }
        }
    val colorScheme = remember(colors, darkTheme) { colors.toColorScheme(darkTheme) }
    CompositionLocalProvider(
        LocalListSurfaceTheme provides theme,
        LocalListSurfaceTypography provides if (market) MarketTypography else ListSurfaceTypography(),
        LocalTicketColors provides colors,
        LocalTicketDarkTheme provides darkTheme,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = if (market) MarketMaterialTypography else ParcoursesTypography,
            content = content,
        )
    }
}
