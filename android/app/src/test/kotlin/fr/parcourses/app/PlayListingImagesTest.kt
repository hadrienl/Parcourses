package fr.parcourses.app

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.repository.ListSummary
import fr.parcourses.core.designsystem.LightTicketColors
import fr.parcourses.core.designsystem.MonoFamily
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.model.ListRole
import fr.parcourses.core.network.dto.ListParticipant
import fr.parcourses.core.network.dto.ListSharing
import fr.parcourses.core.network.dto.PendingInvitation
import fr.parcourses.feature.lists.ItemRow
import fr.parcourses.feature.lists.ItemSection
import fr.parcourses.feature.lists.ItemSuggestion
import fr.parcourses.feature.lists.LastChange
import fr.parcourses.feature.lists.ListDetailScreen
import fr.parcourses.feature.lists.ListDetailUiState
import fr.parcourses.feature.lists.ListSharingUi
import fr.parcourses.feature.lists.LocalSharingClock
import fr.parcourses.feature.lists.MemberChip
import fr.parcourses.feature.lists.ShareListActions
import fr.parcourses.feature.lists.ShareListScreen
import fr.parcourses.feature.lists.ShareListUiState
import fr.parcourses.feature.lists.ShareLoad
import fr.parcourses.feature.shopping.RouteKnowledge
import fr.parcourses.feature.shopping.ShoppingActions
import fr.parcourses.feature.shopping.ShoppingRow
import fr.parcourses.feature.shopping.ShoppingScreen
import fr.parcourses.feature.shopping.ShoppingSection
import fr.parcourses.feature.shopping.ShoppingUiState
import fr.parcourses.feature.storepicker.StoreCandidate
import fr.parcourses.feature.storepicker.StorePickerActions
import fr.parcourses.feature.storepicker.StorePickerPhase
import fr.parcourses.feature.storepicker.StorePickerScreen
import fr.parcourses.feature.storepicker.StorePickerUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.uuid.Uuid

/**
 * Images de la fiche Google Play : captures de téléphone, image de présentation et icône. Même récit et mêmes données
 * que les captures App Store (`AppStoreScreenshotTests`, `UITestDemoData` côté iOS) : la liste « Courses de samedi »
 * saisie dans le désordre, triée le long du trajet appris au Supermarché des Halles. Noms génériques, sans marque ni
 * enseigne, adresses e-mail fictives.
 *
 * Les captures font 1080 × 1920 (9:16, côté court ≥ 1080 px), PNG 24 bits sans transparence comme Play le demande.
 * `bundle exec fastlane android screenshots` (depuis `android/`) les écrit dans
 * `fastlane/metadata/android/fr-FR/images/` ; sans la propriété `parcourses.playListingDir`, la CI compose chaque
 * image et en vérifie la taille, sans rien écrire.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// 432 × 768 dp à 2,5 px par dp (400 dpi) : 1080 × 1920, la largeur d'un grand téléphone.
@Config(qualifiers = "w432dp-h768dp-400dpi", application = Application::class)
class PlayListingImagesTest {
    @get:Rule
    val rule = createComposeRule()

    private val now = Instant.parse("2026-11-14T10:42:00Z")

    /** Compose [content], vérifie sa taille en pixels et l'écrit sous [path] si la génération est demandée. */
    private fun render(
        path: String,
        width: Int,
        height: Int,
        content: @Composable () -> Unit,
    ) {
        rule.setContent {
            CompositionLocalProvider(LocalSharingClock provides { now }) {
                ParcoursesTheme(darkTheme = false) { content() }
            }
        }
        rule.mainClock.advanceTimeBy(SETTLE_MS)
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        assertEquals("largeur de $path", width, bitmap.width)
        assertEquals("hauteur de $path", height, bitmap.height)
        System.getProperty(OUTPUT_PROPERTY)?.let { dir -> writeOpaquePng(bitmap, File(dir, path)) }
    }

    private fun phone(
        name: String,
        content: @Composable () -> Unit,
    ) = render("phoneScreenshots/$name.png", PHONE_WIDTH, PHONE_HEIGHT, content)

    // region Données (UITestDemoData)

    private fun row(
        id: Int,
        label: String,
        quantity: String?,
        aisle: String,
        checked: Boolean = false,
    ) = ShoppingRow("$id", label, quantity, checked, aisle)

    private val bread = row(9, "Pain de campagne", "1", "bakery")
    private val tomatoes = row(3, "Tomates", "6", "produce")
    private val basil = row(6, "Basilic", "1", "produce")
    private val pasta = row(2, "Pâtes", "500 g", "savory-grocery")
    private val oil = row(10, "Huile d'olive", "1", "savory-grocery")
    private val coffee = row(5, "Café moulu", "1", "breakfast")
    private val laundry = row(7, "Lessive", "1", "household")
    private val milk = row(1, "Lait entier", "2", "dairy")
    private val butter = row(4, "Beurre doux", "1", "dairy")
    private val cheese = row(8, "Comté", "200 g", "cheese")

    /** Trajet appris au Supermarché des Halles : boulangerie à l'entrée, le froid au fond. */
    private fun sections(skip: Set<ShoppingRow> = emptySet()): List<ShoppingSection> =
        listOf(
            ShoppingSection("bakery", "Boulangerie, pâtisserie", listOf(bread)),
            ShoppingSection("produce", "Fruits et légumes", listOf(tomatoes, basil)),
            ShoppingSection("savory-grocery", "Épicerie salée", listOf(pasta, oil)),
            ShoppingSection("breakfast", "Petit-déjeuner", listOf(coffee)),
            ShoppingSection("household", "Entretien, droguerie", listOf(laundry)),
            ShoppingSection("dairy", "Crèmerie, œufs, ultra-frais", listOf(milk, butter)),
            ShoppingSection("cheese", "Fromages", listOf(cheese)),
        ).map { section -> section.copy(rows = section.rows - skip) }.filter { it.rows.isNotEmpty() }

    private val sorted =
        ShoppingUiState(
            isLoaded = true,
            name = "Courses de samedi",
            storeName = "Supermarché des Halles",
            toBuy = sections().flatMap { it.rows },
            sections = sections(),
            groupsByAisle = false,
            knowledge = RouteKnowledge.Learned(82),
        )

    /** Les trois premiers articles du trajet sont dans le panier, le fil avance jusqu'aux pâtes. */
    private val shopping: ShoppingUiState
        get() {
            val taken = setOf(bread, tomatoes, basil)
            val rest = sections(skip = taken)
            return sorted.copy(
                toBuy = rest.flatMap { it.rows },
                sections = rest,
                basket = taken.map { it.copy(isChecked = true) },
            )
        }

    private val picker =
        StorePickerUiState(
            phase =
                StorePickerPhase.Precise(
                    proposed =
                        StoreCandidate(
                            "s1",
                            "Supermarché des Halles",
                            address = "Avenue des Pyrénées, Auch",
                            distanceM = 40.0,
                        ),
                    others =
                        listOf(
                            StoreCandidate(
                                "s2",
                                "Supérette du Centre",
                                address = "Rue Dessoles, Auch",
                                distanceM = 650.0,
                            ),
                            StoreCandidate(
                                "s3",
                                "Épicerie du Garros",
                                address = "Quartier du Garros, Auch",
                                distanceM = 1800.0,
                            ),
                        ),
                ),
        )

    private val pickerActions = StorePickerActions({}, {}, {}, {}, {}, {}, {}, {}, {})

    private val lea = Uuid.parse("22222222-2222-4222-8222-222222222222")
    private val tom = Uuid.parse("44444444-4444-4444-8444-444444444444")
    private val me = Uuid.parse("11111111-1111-4111-8111-111111111111")

    private fun item(
        id: String,
        label: String,
        quantity: String?,
        category: String,
        checked: Boolean = false,
        by: String? = null,
    ) = ItemRow(id, label, quantity, category, label.lowercase(), checked, authorMark = by?.take(1), authorName = by)

    /** Liste partagée avec Léa (modifie) et Tom (consulte) : marque d'auteur, dernière modification. */
    private val sharedList =
        ListDetailUiState(
            name = "Courses de la semaine",
            sections =
                listOf(
                    ItemSection(
                        "produce",
                        "Fruits et légumes",
                        listOf(
                            item("1", "Pommes", "1 kg", "produce"),
                            item("2", "Courgettes", "3", "produce", by = "Léa"),
                            item("3", "Salade", "1", "produce"),
                        ),
                    ),
                    ItemSection(
                        "dairy",
                        "Crèmerie, œufs, ultra-frais",
                        listOf(
                            item("4", "Œufs", "12", "dairy"),
                            item("5", "Yaourts nature", "8", "dairy", by = "Léa"),
                            item("6", "Crème fraîche", "1", "dairy", checked = true),
                        ),
                    ),
                    ItemSection(
                        "savory-grocery",
                        "Épicerie salée",
                        listOf(
                            item("7", "Riz basmati", "1 kg", "savory-grocery"),
                            item("8", "Pois chiches", "2", "savory-grocery"),
                        ),
                    ),
                ),
            isLoaded = true,
            sharing =
                ListSharingUi(
                    others =
                        listOf(
                            MemberChip(lea.toString(), "L", "Léa", ListRole.Editor),
                            MemberChip(tom.toString(), "T", "Tom", ListRole.Viewer),
                        ),
                    lastChange = LastChange("Léa", now - 2.minutes),
                ),
        )

    /**
     * Saisie rapide : les articles tapés à la va-vite, fautes comprises (« mozarella », « yahourt »), sont rangés par
     * rayon ; la saisie en cours propose les articles déjà connus.
     */
    private val entry =
        ListDetailUiState(
            name = "Pique-nique",
            sections =
                listOf(
                    ItemSection(
                        "produce",
                        "Fruits et légumes",
                        listOf(item("1", "Tomates cerises", "250 g", "produce"), item("2", "Melon", "1", "produce")),
                    ),
                    ItemSection("bakery", "Boulangerie, pâtisserie", listOf(item("3", "Baguette", "2", "bakery"))),
                    ItemSection("cheese", "Fromages", listOf(item("4", "Mozarella", "2", "cheese"))),
                    ItemSection("dairy", "Crèmerie, œufs, ultra-frais", listOf(item("5", "Yahourt", "4", "dairy"))),
                ),
            suggestions =
                listOf(
                    ItemSuggestion("chips nature", "Chips nature", null, "snacks", 3, null),
                    ItemSuggestion("chipolata", "Chipolatas", null, "butcher", 1, null),
                ),
            isLoaded = true,
        )

    private val share =
        ShareListUiState(
            listName = "Courses de la semaine",
            load = ShareLoad.Loaded,
            sharing =
                ListSharing(
                    listId = Uuid.parse("88888888-8888-4888-8888-000000000001"),
                    role = ListRole.Owner,
                    owner = ListParticipant(me, "Camille", isMe = true),
                    members =
                        listOf(
                            ListParticipant(lea, "Léa", ListRole.Editor, joinedAt = now - 2.days),
                            ListParticipant(tom, "Tom", ListRole.Viewer, joinedAt = now - 1.days),
                        ),
                    invitations =
                        listOf(
                            PendingInvitation(
                                Uuid.parse("77777777-7777-4777-8777-000000000001"),
                                "sacha@exemple.fr",
                                ListRole.Editor,
                                now,
                                now + 7.days,
                            ),
                        ),
                ),
        )

    // endregion

    // region Captures de téléphone, dans l'ordre de la fiche

    @Test
    fun sortedList() =
        phone("1-liste-triee") { ShoppingScreen(sorted, TextFieldState(), ShoppingActions(), announce = {}) }

    @Test
    fun storeChoice() = phone("2-magasin") { StorePickerScreen(picker, TextFieldState(), pickerActions) }

    @Test
    fun shoppingMode() =
        phone("3-mode-courses") { ShoppingScreen(shopping, TextFieldState(), ShoppingActions(), announce = {}) }

    @Test
    fun sharedList() =
        phone("4-liste-partagee") {
            ListDetailScreen(sharedList, TextFieldState(), {}, {}, {}, {}, {}, {}, onStartShopping = {}, onShare = {})
        }

    @Test
    fun quickEntry() =
        phone("5-saisie") {
            ListDetailScreen(entry, TextFieldState("Chi"), {}, {}, {}, {}, {}, {}, onStartShopping = {}, onShare = {})
        }

    @Test
    fun shareList() = phone("6-partage") { ShareListScreen(share, TextFieldState(), ShareListActions()) }

    // endregion

    // region Image de présentation et icône

    /** 1024 × 500 : 512 × 250 dp à 2 px par dp. */
    @Test
    @Config(qualifiers = "w512dp-h250dp-land-xhdpi")
    fun featureGraphic() = render("featureGraphic.png", FEATURE_WIDTH, FEATURE_HEIGHT) { FeatureGraphic() }

    /** 512 × 512 : l'icône adaptative (fond moutarde, panier) en carré plein, Play en arrondit les coins. */
    @Test
    @Config(qualifiers = "w256dp-h256dp-xhdpi")
    fun icon() =
        render("icon.png", ICON_SIZE, ICON_SIZE) {
            Box(Modifier.fillMaxSize().background(ICON_BACKGROUND)) {
                Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.fillMaxSize())
            }
        }

    /**
     * Le bureau de l'app, l'icône et le nom à gauche avec la promesse de la fiche, et à droite le vrai ticket du mode
     * courses au début du trajet, comme sur l'image de partage du site (`site/og.png`).
     */
    @Composable
    private fun FeatureGraphic() {
        val colors = LightTicketColors
        Box(Modifier.fillMaxSize().background(colors.desk)) {
            Column(Modifier.padding(start = 28.dp, top = 30.dp).width(250.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(ICON_BACKGROUND)) {
                        Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.fillMaxSize())
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Parcourses",
                        style = headline.copy(fontSize = 19.sp, letterSpacing = 0.em),
                        color = colors.ink,
                    )
                }
                Spacer(Modifier.height(26.dp))
                Text(
                    "Votre liste de courses, dans l'ordre des rayons",
                    style = headline,
                    color = colors.ink,
                )
                Spacer(Modifier.height(14.dp))
                Text(
                    "L'ordre des rayons, appris avec les courses de tous",
                    style = TextStyle(fontFamily = MonoFamily, fontSize = 10.sp, lineHeight = 14.sp),
                    color = colors.inkMuted,
                )
            }
            // Le mode courses à la taille d'un téléphone, réduit par la densité et coupé par le bas de l'image. Pas de
            // `graphicsLayer` : le fil se cale sur les positions des lignes dans la racine, qu'une transformation fausse.
            val density = LocalDensity.current
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 22.dp, end = 30.dp)
                    .wrapContentSize(Alignment.TopEnd, unbounded = true)
                    .size(PHONE_WIDTH_DP * TICKET_SCALE, PHONE_HEIGHT_DP * TICKET_SCALE)
                    .shadow(12.dp, RoundedCornerShape(10.dp))
                    .clip(RoundedCornerShape(10.dp)),
            ) {
                CompositionLocalProvider(LocalDensity provides Density(density.density * TICKET_SCALE)) {
                    ShoppingScreen(sorted, TextFieldState(), ShoppingActions(), announce = {})
                }
            }
        }
    }

    private val headline =
        TextStyle(
            fontFamily = MonoFamily,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 23.sp,
            lineHeight = 28.sp,
            letterSpacing = (-0.02).em,
        )

    // endregion

    private companion object {
        /** Dossier `images/` de la fiche fr-FR, passé par Gradle avec `-Pparcourses.playListing`. */
        const val OUTPUT_PROPERTY = "parcourses.playListingDir"
        const val SETTLE_MS = 1_000L
        const val PHONE_WIDTH = 1080
        const val PHONE_HEIGHT = 1920
        const val FEATURE_WIDTH = 1024
        const val FEATURE_HEIGHT = 500
        const val ICON_SIZE = 512
        const val TICKET_SCALE = 0.56f
        val PHONE_WIDTH_DP = 360.dp
        val PHONE_HEIGHT_DP = 640.dp
        val ICON_BACKGROUND = Color(0xFFDDB454)

        /** PNG 24 bits : Play refuse la transparence dans les captures et l'image de présentation. */
        fun writeOpaquePng(
            bitmap: Bitmap,
            file: File,
        ) {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val image = BufferedImage(bitmap.width, bitmap.height, BufferedImage.TYPE_INT_RGB)
            image.setRGB(0, 0, bitmap.width, bitmap.height, pixels, 0, bitmap.width)
            file.parentFile?.mkdirs()
            check(ImageIO.write(image, "png", file)) { "aucun encodeur PNG pour $file" }
        }
    }
}
