package fr.parcourses.core.designsystem

import androidx.compose.runtime.Immutable

/**
 * Palettes du mois (#285) : thème de base (« Marché »), puis un thème et un panier par mois. Valeurs de
 * `shared/test-vectors/monthly-theme/001-palettes.json`, communes avec iOS. Les couleurs qui portent un sens (herbe,
 * safran, rouge, rayons) et l'encre ne changent pas : elles restent dans [kitchenColors].
 */
enum class KitchenPalette(
    internal val basket: KitchenIllustrations,
    internal val light: KitchenShades,
    /** Accent clair en contraste augmenté. */
    internal val accentHigh: Long,
    internal val dark: KitchenShades,
) {
    Base(
        basket = KitchenIllustrations.Home,
        light =
            KitchenShades(
                canvas = 0xFFFBF3E6,
                card = 0xFFFFFDF8,
                band = 0xFFF8E6CF,
                divider = 0xFFEADFCF,
                photoBackdrop = 0xFFFDF4E6,
                accent = 0xFFB93A12,
                onAccent = 0xFFFFFFFF,
                accentContainer = 0xFFFBDCCB,
                onAccentContainer = 0xFF6E1F05,
            ),
        accentHigh = 0xFF8F2A0A,
        dark =
            KitchenShades(
                canvas = 0xFF1B1512,
                card = 0xFF271F1A,
                band = 0xFF2A211B,
                divider = 0xFF3A2F28,
                photoBackdrop = 0xFFE4DBCF,
                accent = 0xFFFF9468,
                onAccent = 0xFF3A1203,
                accentContainer = 0xFF5A2814,
                onAccentContainer = 0xFFFFDCCB,
            ),
    ),

    January(
        basket = KitchenIllustrations.BasketJanuary,
        light =
            KitchenShades(
                canvas = 0xFFEAF5FD,
                card = 0xFFF9FDFF,
                band = 0xFFDAEAF7,
                divider = 0xFFD4E2EC,
                photoBackdrop = 0xFFECF6FD,
                accent = 0xFF29599F,
                onAccent = 0xFFFFFFFF,
                accentContainer = 0xFFD3E4FE,
                onAccentContainer = 0xFF15396D,
            ),
        accentHigh = 0xFF254F8D,
        dark =
            KitchenShades(
                canvas = 0xFF10171C,
                card = 0xFF192228,
                band = 0xFF1D262C,
                divider = 0xFF2A343C,
                photoBackdrop = 0xFFE4DBCF,
                accent = 0xFF95B3F1,
                onAccent = 0xFF0B1F3B,
                accentContainer = 0xFF233B5E,
                onAccentContainer = 0xFFD6E6FE,
            ),
    ),

    February(
        basket = KitchenIllustrations.BasketFebruary,
        light =
            KitchenShades(
                canvas = 0xFFF5F0FD,
                card = 0xFFFDFBFE,
                band = 0xFFECE4F7,
                divider = 0xFFE3DCEC,
                photoBackdrop = 0xFFF7F2FE,
                accent = 0xFF5739A5,
                onAccent = 0xFFFFFFFF,
                accentContainer = 0xFFE2DFFE,
                onAccentContainer = 0xFF402A7B,
            ),
        accentHigh = 0xFF4F3594,
        dark =
            KitchenShades(
                canvas = 0xFF18141C,
                card = 0xFF221E27,
                band = 0xFF26222C,
                divider = 0xFF35303C,
                photoBackdrop = 0xFFE4DBCF,
                accent = 0xFFB4A8F5,
                onAccent = 0xFF201939,
                accentContainer = 0xFF3B3163,
                onAccentContainer = 0xFFE4E0FF,
            ),
    ),

    March(
        basket = KitchenIllustrations.BasketMarch,
        light =
            KitchenShades(
                canvas = 0xFFFAF4D4,
                card = 0xFFFEFCF6,
                band = 0xFFF3E9B9,
                divider = 0xFFE9E1B9,
                photoBackdrop = 0xFFFBF5D9,
                accent = 0xFF8B5C00,
                onAccent = 0xFFFFFFFF,
                accentContainer = 0xFFF6DFC2,
                onAccentContainer = 0xFF513400,
            ),
        accentHigh = 0xFF6E4700,
        dark =
            KitchenShades(
                canvas = 0xFF19160A,
                card = 0xFF242112,
                band = 0xFF282516,
                divider = 0xFF373321,
                photoBackdrop = 0xFFE4DBCF,
                accent = 0xFFE5A74B,
                onAccent = 0xFF2E1B00,
                accentContainer = 0xFF4E350F,
                onAccentContainer = 0xFFF7E1C4,
            ),
    ),

    April(
        basket = KitchenIllustrations.BasketApril,
        light =
            KitchenShades(
                canvas = 0xFFFEEEF2,
                card = 0xFFFFFBFC,
                band = 0xFFFAE0E7,
                divider = 0xFFEFD9DF,
                photoBackdrop = 0xFFFEF0F4,
                accent = 0xFFB3306E,
                onAccent = 0xFFFFFFFF,
                accentContainer = 0xFFFED7E4,
                onAccentContainer = 0xFF710A40,
            ),
        accentHigh = 0xFF921F57,
        dark =
            KitchenShades(
                canvas = 0xFF1C1316,
                card = 0xFF281D20,
                band = 0xFF2C2124,
                divider = 0xFF3D2E32,
                photoBackdrop = 0xFFE4DBCF,
                accent = 0xFFF197B9,
                onAccent = 0xFF341120,
                accentContainer = 0xFF5C253C,
                onAccentContainer = 0xFFFFD9E5,
            ),
    ),

    May(
        basket = KitchenIllustrations.BasketMay,
        light =
            KitchenShades(
                canvas = 0xFFEDF7E6,
                card = 0xFFFAFDF8,
                band = 0xFFDFEDD5,
                divider = 0xFFD8E4D0,
                photoBackdrop = 0xFFEFF8E9,
                accent = 0xFF8548BA,
                onAccent = 0xFFFFFFFF,
                accentContainer = 0xFFEBDBFF,
                onAccentContainer = 0xFF502176,
            ),
        accentHigh = 0xFF6B3598,
        dark =
            KitchenShades(
                canvas = 0xFF131810,
                card = 0xFF1D2219,
                band = 0xFF21271C,
                divider = 0xFF2E3629,
                photoBackdrop = 0xFFE4DBCF,
                accent = 0xFFC9A1F3,
                onAccent = 0xFF261735,
                accentContainer = 0xFF462D5D,
                onAccentContainer = 0xFFECDDFD,
            ),
    ),

    June(
        basket = KitchenIllustrations.BasketJune,
        light =
            KitchenShades(
                canvas = 0xFFFFEFEC,
                card = 0xFFFEFBFB,
                band = 0xFFFDE0DC,
                divider = 0xFFF2D9D6,
                photoBackdrop = 0xFFFFF1EF,
                accent = 0xFFB91C52,
                onAccent = 0xFFFFFFFF,
                accentContainer = 0xFFFFD7DD,
                onAccentContainer = 0xFF76002F,
            ),
        accentHigh = 0xFF9C1043,
        dark =
            KitchenShades(
                canvas = 0xFF1D1312,
                card = 0xFF291D1B,
                band = 0xFF2D211F,
                divider = 0xFF3E2F2C,
                photoBackdrop = 0xFFE4DBCF,
                accent = 0xFFFD92A7,
                onAccent = 0xFF36111A,
                accentContainer = 0xFF5E2432,
                onAccentContainer = 0xFFFEDADF,
            ),
    ),

    July(
        basket = KitchenIllustrations.BasketJuly,
        light =
            KitchenShades(
                canvas = 0xFFFCF2DA,
                card = 0xFFFFFCF5,
                band = 0xFFF6E7C2,
                divider = 0xFFEBDFC0,
                photoBackdrop = 0xFFFDF4DE,
                accent = 0xFF4B54BF,
                onAccent = 0xFFFFFFFF,
                accentContainer = 0xFFDAE1FF,
                onAccentContainer = 0xFF2B2F7F,
            ),
        accentHigh = 0xFF3E45A2,
        dark =
            KitchenShades(
                canvas = 0xFF1A160B,
                card = 0xFF252013,
                band = 0xFF292417,
                divider = 0xFF393222,
                photoBackdrop = 0xFFE4DBCF,
                accent = 0xFFA0AEF3,
                onAccent = 0xFF171C3B,
                accentContainer = 0xFF2E3566,
                onAccentContainer = 0xFFDDE3FE,
            ),
    ),

    August(
        basket = KitchenIllustrations.BasketAugust,
        light =
            KitchenShades(
                canvas = 0xFFFBF2E3,
                card = 0xFFFEFCF7,
                band = 0xFFF4E6D0,
                divider = 0xFFE9DECC,
                photoBackdrop = 0xFFFCF3E6,
                accent = 0xFF006B8F,
                onAccent = 0xFFFFFFFF,
                accentContainer = 0xFFC8E9FA,
                onAccentContainer = 0xFF004057,
            ),
        accentHigh = 0xFF015674,
        dark =
            KitchenShades(
                canvas = 0xFF1A150E,
                card = 0xFF252016,
                band = 0xFF2A241A,
                divider = 0xFF393226,
                photoBackdrop = 0xFFE4DBCF,
                accent = 0xFF67BCE4,
                onAccent = 0xFF002331,
                accentContainer = 0xFF134053,
                onAccentContainer = 0xFFC7EBFD,
            ),
    ),

    September(
        basket = KitchenIllustrations.BasketSeptember,
        light =
            KitchenShades(
                canvas = 0xFFFEF0E4,
                card = 0xFFFEFBF9,
                band = 0xFFF9E4D2,
                divider = 0xFFEEDCCE,
                photoBackdrop = 0xFFFFF2E7,
                accent = 0xFF782C63,
                onAccent = 0xFFFFFFFF,
                accentContainer = 0xFFFBD7ED,
                onAccentContainer = 0xFF5D234D,
            ),
        accentHigh = 0xFF6D2A5A,
        dark =
            KitchenShades(
                canvas = 0xFF1B140E,
                card = 0xFF271F17,
                band = 0xFF2C221B,
                divider = 0xFF3C3027,
                photoBackdrop = 0xFFE4DBCF,
                accent = 0xFFE19DCA,
                onAccent = 0xFF311228,
                accentContainer = 0xFF522B46,
                onAccentContainer = 0xFFFADAEE,
            ),
    ),

    October(
        basket = KitchenIllustrations.BasketOctober,
        light =
            KitchenShades(
                canvas = 0xFFFFF0E2,
                card = 0xFFFFFBF9,
                band = 0xFFFFE2C7,
                divider = 0xFFF7DABD,
                photoBackdrop = 0xFFFEF2E7,
                accent = 0xFF9D4000,
                onAccent = 0xFFFFFFFF,
                accentContainer = 0xFFFFDAC9,
                onAccentContainer = 0xFF652600,
            ),
        accentHigh = 0xFF873701,
        dark =
            KitchenShades(
                canvas = 0xFF1D140B,
                card = 0xFF291E13,
                band = 0xFF2D2217,
                divider = 0xFF3E3022,
                photoBackdrop = 0xFFE4DBCF,
                accent = 0xFFFA9B59,
                onAccent = 0xFF351404,
                accentContainer = 0xFF5C2A10,
                onAccentContainer = 0xFFFEDCCD,
            ),
    ),

    November(
        basket = KitchenIllustrations.BasketNovember,
        light =
            KitchenShades(
                canvas = 0xFFFAF1EB,
                card = 0xFFFEFBFA,
                band = 0xFFF3E5DC,
                divider = 0xFFE9DDD6,
                photoBackdrop = 0xFFFBF2ED,
                accent = 0xFF724529,
                onAccent = 0xFFFFFFFF,
                accentContainer = 0xFFF4DED1,
                onAccentContainer = 0xFF53311B,
            ),
        accentHigh = 0xFF684027,
        dark =
            KitchenShades(
                canvas = 0xFF1B1411,
                card = 0xFF271F1A,
                band = 0xFF2B221D,
                divider = 0xFF3B302A,
                photoBackdrop = 0xFFE4DBCF,
                accent = 0xFFDBA788,
                onAccent = 0xFF351501,
                accentContainer = 0xFF4C3426,
                onAccentContainer = 0xFFFEDDCA,
            ),
    ),

    December(
        basket = KitchenIllustrations.BasketDecember,
        light =
            KitchenShades(
                canvas = 0xFFEAF6EF,
                card = 0xFFF9FDFB,
                band = 0xFFDBEDE2,
                divider = 0xFFD5E4DB,
                photoBackdrop = 0xFFEDF8F1,
                accent = 0xFF900E32,
                onAccent = 0xFFFFFFFF,
                accentContainer = 0xFFFED8DA,
                onAccentContainer = 0xFF711128,
            ),
        accentHigh = 0xFF82132F,
        dark =
            KitchenShades(
                canvas = 0xFF101814,
                card = 0xFF1A231E,
                band = 0xFF1D2722,
                divider = 0xFF2A362F,
                photoBackdrop = 0xFFE4DBCF,
                accent = 0xFFEC9DA3,
                onAccent = 0xFF361116,
                accentContainer = 0xFF5F252D,
                onAccentContainer = 0xFFFFDADC,
            ),
    ),
    ;

    /** Nom commun avec iOS et les vecteurs. */
    val id: String get() = name.lowercase()

    companion object {
        /** [month] : de 1 à 12. */
        fun of(month: Int): KitchenPalette = entries[month]
    }
}

/** Jetons de [Kitchen] qui suivent le mois, en clair ou en sombre (ARGB). */
@Immutable
internal data class KitchenShades(
    val canvas: Long,
    val card: Long,
    val band: Long,
    val divider: Long,
    val photoBackdrop: Long,
    val accent: Long,
    val onAccent: Long,
    val accentContainer: Long,
    val onAccentContainer: Long,
)
