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

/** Valeurs Kitchen/Marché d'iOS, y compris les variantes de contraste augmenté. Aucun jeton global n'est changé. */
internal fun marketListColors(
    dark: Boolean,
    highContrast: Boolean,
): TicketColors {
    val base = if (dark) DarkTicketColors else LightTicketColors

    fun color(
        light: Long,
        night: Long,
        lightHigh: Long = light,
        nightHigh: Long = night,
    ): Color {
        val normal = if (dark) night else light
        val increased = if (dark) nightHigh else lightHigh
        return Color(if (highContrast) increased else normal)
    }
    return base.copy(
        desk = color(light = 0xFFFBF3E6, night = 0xFF1B1512),
        paper = color(light = 0xFFFBF3E6, night = 0xFF1B1512),
        paperEdge = color(light = 0xFFF8E6CF, night = 0xFF2A211B),
        ink = color(light = 0xFF2A1F17, night = 0xFFF7EDE2, lightHigh = 0xFF1A120C, nightHigh = 0xFFFFF8F0),
        inkMuted = color(light = 0xFF6B5849, night = 0xFFC9B7A6, lightHigh = 0xFF4F3F33, nightHigh = 0xFFDCCDBF),
        accent = color(light = 0xFFB93A12, night = 0xFFFF9468, lightHigh = 0xFF8F2A0A),
        onAccent = color(light = 0xFFFFFFFF, night = 0xFF3A1203),
        thread = color(light = 0xFF2F6B3A, night = 0xFF93D3A0, lightHigh = 0xFF245530),
        threadIdle = color(light = 0xFFEADFCF, night = 0xFF3A2F28, lightHigh = 0xFF8F7B69, nightHigh = 0xFF9C8A7A),
        threadIdleHighContrast = color(light = 0xFF8F7B69, night = 0xFF9C8A7A),
        checked = color(light = 0xFF6B5849, night = 0xFFC9B7A6, lightHigh = 0xFF4F3F33, nightHigh = 0xFFDCCDBF),
        inverseAccent = color(light = 0xFFFF9468, night = 0xFFB93A12),
        caution = color(light = 0xFF6A4300, night = 0xFFFCE2A8),
        cautionFill = color(light = 0xFFFCE6B4, night = 0xFF4A3612),
        accentFill = color(light = 0xFFFBDCCB, night = 0xFF5A2814),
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
    val colors =
        remember(market, darkTheme, accessibility.highContrast) {
            if (market) {
                marketListColors(darkTheme, accessibility.highContrast)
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
