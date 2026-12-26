package fr.parcourses.app

import android.app.Application
import android.content.Context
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.EntryAnalyzer
import fr.parcourses.core.designsystem.DishPhotos
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.LocalMenuImages
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.designsystem.PhotoMetrics
import fr.parcourses.core.designsystem.StandardPhotoLoader
import fr.parcourses.core.designsystem.StandardPhotos
import fr.parcourses.core.dictation.DictationCenter
import fr.parcourses.core.dictation.ScreenDictation
import fr.parcourses.core.dictation.ScriptedTranscription
import fr.parcourses.core.dictation.ScriptedTranscription.Script
import fr.parcourses.core.dictation.TAG_ADD
import fr.parcourses.core.dictation.TAG_DICTATE
import fr.parcourses.core.dictation.TAG_DONE
import fr.parcourses.core.dictation.TAG_TRANSCRIPT
import fr.parcourses.core.model.ListRole
import fr.parcourses.core.model.MenuCalendar
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuRecipe
import fr.parcourses.core.model.MenuSnapshot
import fr.parcourses.core.model.RecipeTimes
import fr.parcourses.feature.lists.ItemRow
import fr.parcourses.feature.lists.ItemSection
import fr.parcourses.feature.lists.ItemSuggestion
import fr.parcourses.feature.lists.LastChange
import fr.parcourses.feature.lists.ListDetailScreen
import fr.parcourses.feature.lists.ListDetailUiState
import fr.parcourses.feature.lists.ListSharingUi
import fr.parcourses.feature.lists.LocalSharingClock
import fr.parcourses.feature.lists.MemberChip
import fr.parcourses.feature.lists.MenusActions
import fr.parcourses.feature.lists.MenusUi
import fr.parcourses.feature.lists.MenusView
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.awt.image.BufferedImage
import java.io.File
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import javax.imageio.ImageIO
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
        act: () -> Unit = {},
        content: @Composable () -> Unit,
    ) {
        rule.setContent {
            CompositionLocalProvider(LocalSharingClock provides { now }) {
                ParcoursesTheme(darkTheme = false) { content() }
            }
        }
        act()
        rule.mainClock.advanceTimeBy(SETTLE_MS)
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        assertEquals("largeur de $path", width, bitmap.width)
        assertEquals("hauteur de $path", height, bitmap.height)
        System.getProperty(OUTPUT_PROPERTY)?.let { dir -> writeOpaquePng(bitmap, File(dir, path)) }
    }

    private fun phone(
        name: String,
        act: () -> Unit = {},
        content: @Composable () -> Unit,
    ) = render("phoneScreenshots/$name.png", PHONE_WIDTH, PHONE_HEIGHT, act, content)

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
                            address = "Avenue des Halles",
                            distanceM = 40.0,
                        ),
                    others =
                        listOf(
                            StoreCandidate(
                                "s2",
                                "Supérette du Centre",
                                address = "Rue du Centre",
                                distanceM = 650.0,
                            ),
                            StoreCandidate(
                                "s3",
                                "Épicerie du Marché",
                                address = "Place du Marché",
                                distanceM = 1800.0,
                            ),
                        ),
                ),
        )

    private val pickerActions = StorePickerActions({}, {}, {}, {}, {}, {}, {}, {}, {})

    private val lea = Uuid.parse("22222222-2222-4222-8222-222222222222")
    private val tom = Uuid.parse("44444444-4444-4444-8444-444444444444")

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

    /** Semaine du lundi 14 décembre ; le plat illustré est celui du jour. */
    private fun dish(
        id: Int,
        date: String,
        name: String,
        vararg ingredients: String,
    ) = MenuEntry(
        "d$id",
        "cal",
        date,
        id,
        4.0,
        MenuRecipe(name, ingredients.toList(), RecipeTimes.of("PT15M", "PT20M", null), null),
    )

    /** Dans l'app, c'est la durée écrite dans l'étape qui lance le minuteur. */
    private val illustratedEntry =
        IllustratedRecipeFixture.recipe.replace("laissez cuire.", "laissez cuire 15 min.").let {
            IllustratedRecipeFixture.json(
                """{"id":"e1","calendar_id":"cal","revision":1,"date":"$MENU_DAY","servings":2,"recipe":$it}""",
            )
        }

    private val menus =
        MenusUi(
            snapshot =
                MenuSnapshot(
                    calendars = listOf(MenuCalendar("cal", "Menus du foyer", "owner")),
                    entries =
                        listOf(
                            checkNotNull(illustratedEntry.toMenuEntry()),
                            dish(1, "2026-12-15", "Gratin de courgettes", "Courgettes", "Œufs", "Riz"),
                            dish(2, "2026-12-16", "Soupe de potiron", "Potiron", "Oignons", "Crème fraîche"),
                            dish(3, "2026-12-17", "Curry de pois chiches", "Lait de coco", "Riz"),
                            dish(4, "2026-12-18", "Salade de tomates", "Tomates", "Basilic"),
                        ).sortedBy { it.date },
                ),
            calendarId = "cal",
            week = LocalDate.of(2026, 12, 14),
            today = MENU_DAY,
        )

    // endregion

    // region Captures de téléphone, dans l'ordre de la fiche

    @Test
    fun sortedList() {
        val dictation = scriptedDictation()
        phone("1-liste-triee") {
            ShoppingScreen(sorted, TextFieldState(), ShoppingActions(), announce = {}, dictation = dictation)
        }
    }

    @Test
    fun weekMenus() =
        illustrated("2-menus") {
            val navigation = remember { newNavigation().apply { select(AppTab.Menus) } }
            RootTabs(navigation, invitations = 0, keyboard = false) { MenusView(menus, MenusActions()) }
        }

    /** Première étape faite : son minuteur tourne, la suivante est en cours. */
    @Test
    fun recipeTimer() {
        // Étape cochée il y a un peu plus de trois minutes : le minuteur a visiblement avancé.
        val started = Clock.offset(Clock.systemUTC(), Duration.ofSeconds(-ELAPSED_SECONDS))
        val context = ApplicationProvider.getApplicationContext<Application>()
        val store = RecipeProgressStore(context.getSharedPreferences("menus", Context.MODE_PRIVATE), { "a" }, started)
        store.toggleStep("e1", 1, 0, RECIPE_TIMER)
        val kitchen =
            RecipeKitchen(today = MENU_DAY, photosReady = true, favorite = RecipeFavoriteControl(true))
        decodeThumbnails("Spaghetti", "Ail", "Huile d’olive", "Basilic")
        illustrated("3-recette", act = { scrollTo(recipeStepTag(0), above = STEP_MARGIN_PX) }) {
            RecipeDetail(illustratedEntry, RecipeDetailMode.Cooking, store, {}, kitchen = kitchen)
        }
    }

    @Test
    fun shoppingMode() {
        val dictation = scriptedDictation()
        phone("4-mode-courses") {
            ShoppingScreen(shopping, TextFieldState(), ShoppingActions(), announce = {}, dictation = dictation)
        }
    }

    @Test
    fun dictation() {
        val dictation = scriptedDictation()
        decodeThumbnails("lait", "yaourts nature", "pain de campagne")
        phone(
            "5-dictee",
            act = {
                tapWhenShown(TAG_DICTATE)
                waitFor(TAG_TRANSCRIPT)
                tapWhenShown(TAG_DONE)
                waitFor(TAG_ADD)
            },
        ) {
            ListDetailScreen(
                sharedList,
                TextFieldState(),
                {},
                {},
                {},
                {},
                {},
                {},
                onStartShopping = {},
                onShare = {},
                dictation = dictation,
            )
        }
    }

    @Test
    fun sharedList() {
        val dictation = scriptedDictation()
        phone("6-liste-partagee") {
            ListDetailScreen(
                sharedList,
                TextFieldState(),
                {},
                {},
                {},
                {},
                {},
                {},
                onStartShopping = {},
                onShare = {},
                dictation = dictation,
            )
        }
    }

    @Test
    fun storeChoice() = phone("7-magasin") { StorePickerScreen(picker, TextFieldState(), pickerActions) }

    @Test
    fun quickEntry() =
        phone("8-saisie") {
            ListDetailScreen(entry, TextFieldState("Chi"), {}, {}, {}, {}, {}, {}, onStartShopping = {}, onShare = {})
        }

    /** Écran avec les photos de recettes et d'ingrédients, prêtes avant la composition. */
    private fun illustrated(
        name: String,
        act: () -> Unit = {},
        content: @Composable () -> Unit,
    ) {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val dishes = menus.snapshot.entries.map { it.recipe.ingredients }
        DishPhotos.prepare(context, Density(context), dishes)
        val images = IllustratedRecipeFixture.cache()
        phone(name, act) { CompositionLocalProvider(LocalMenuImages provides images) { content() } }
    }

    /** Vignettes des lignes, décodées d'avance : l'app les décode hors du fil principal, la capture n'attend pas. */
    private fun decodeThumbnails(vararg labels: String) {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val pixels = with(Density(context)) { PhotoMetrics.thumbnail.roundToPx() }
        labels.mapNotNull(StandardPhotos::key).forEach { StandardPhotoLoader.image(context, it, pixels) }
    }

    /** Amène [tag] en haut de l'écran, en laissant [above] pixels au-dessus : l'en-tête recouvre le haut de la liste. */
    private fun scrollTo(
        tag: String,
        above: Float,
    ) {
        val list = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        list.performScrollToNode(hasTestTag(tag))
        list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -above) }
    }

    /** Dictée disponible, comme sur un téléphone Android 13 et plus : le micro s'affiche à la place du « + ». */
    private fun scriptedDictation(): ScreenDictation {
        val scope = CoroutineScope(Dispatchers.Main + Job())
        val center = DictationCenter(ScriptedTranscription(Script.Says(PHRASE), scope), scope = scope)
        runBlocking { center.refresh() }
        return ScreenDictation(center, EntryAnalyzer()) { emptyList() }
    }

    private fun waitFor(tag: String) {
        rule.waitUntil(WAIT_MS) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tapWhenShown(tag: String) {
        waitFor(tag)
        rule.onNodeWithTag(tag).performClick()
    }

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
     * Le fond de l'app, l'icône et le nom à gauche avec la promesse de la fiche, et à droite le vrai ticket du mode
     * courses au début du trajet, comme sur l'image de partage du site (`site/og.png`).
     */
    @Composable
    private fun FeatureGraphic() {
        val colors = Kitchen.colors
        Box(Modifier.fillMaxSize().background(colors.canvas)) {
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
                    "Et vos menus de la semaine la remplissent.",
                    style = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 12.sp, lineHeight = 16.sp),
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
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 23.sp,
            lineHeight = 28.sp,
            letterSpacing = (-0.02).em,
        )

    // endregion

    private companion object {
        /** Dossier `images/` de la fiche fr-FR, passé par Gradle avec `-Pparcourses.playListing`. */
        const val OUTPUT_PROPERTY = "parcourses.playListingDir"
        const val SETTLE_MS = 2_000L
        const val WAIT_MS = 10_000L
        const val PHRASE = "du lait, trois yaourts nature et du pain de campagne"
        const val RECIPE_TIMER = 15 * 60
        const val ELAPSED_SECONDS = 192L
        const val STEP_MARGIN_PX = 130f
        const val PHONE_WIDTH = 1080
        const val PHONE_HEIGHT = 1920
        const val FEATURE_WIDTH = 1024
        const val FEATURE_HEIGHT = 500
        const val ICON_SIZE = 512
        const val TICKET_SCALE = 0.56f
        val PHONE_WIDTH_DP = 360.dp
        val PHONE_HEIGHT_DP = 640.dp
        val MENU_DAY: LocalDate = LocalDate.of(2026, 12, 14)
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
