package fr.parcourses.core.designsystem

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.parcourses.core.categorizer.CategoryClassifier
import fr.parcourses.core.categorizer.StandardPhotoCatalog
import fr.parcourses.core.categorizer.matchStandardPhoto
import fr.parcourses.core.model.MenuImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

/**
 * Photos standard des produits (#182), embarquées : `shared/catalog/photos/256/<clé>.webp`, ajouté aux assets du
 * module. Aucun appel réseau. Mêmes noms qu'iOS (`StandardPhotos`, `StandardPhotoLoader`).
 */
object StandardPhotos {
    /** Côté des fichiers embarqués, en pixels. */
    const val PIXEL_SIDE = 256

    /** Clé de la photo standard d'un libellé, ou `null` (`matchStandardPhoto`, même règle qu'iOS et Deno). */
    fun key(label: String): String? =
        keys.getOrPut(label) { Optional.ofNullable(matchStandardPhoto(label)) }.orElse(null)

    // Libellé → clé, mémorisé comme sur iOS : les lignes sont redessinées souvent, le libellé change peu.
    private val keys = ConcurrentHashMap<String, Optional<String>>()

    /** Nom de l'asset d'une clé. */
    fun asset(key: String): String = "$key.webp"

    // Lu au premier ingrédient affiché, pendant la composition : [warmUp] le crée avant, hors du fil principal.
    private val classifier by lazy { CategoryClassifier() }
    private val aisles = ConcurrentHashMap<String, String>()

    /** Rayon d'un libellé hors liste (ingrédient de recette), pour l'icône de repli ; mémorisé. Même nom qu'iOS. */
    fun aisle(label: String): String = aisles.getOrPut(label) { classifier.classify(label).categoryId }

    /**
     * Lit le catalogue des photos et crée le classifieur des ingrédients (dictionnaire de mots-clés, tables) : à
     * appeler au lancement, hors du fil principal. Sinon, la première liste ou la première recette ouverte les lit
     * pendant sa composition, sur le fil principal. Les deux sont paresseux et synchronisés : un écran qui les demande
     * pendant la lecture attend sa fin, sans la refaire.
     */
    fun warmUp() {
        StandardPhotoCatalog.default
        classifier
    }
}

/** Tailles des photos (jetons `kitchen.photo` de #202), mêmes valeurs qu'iOS (`PhotoMetrics`). */
object PhotoMetrics {
    /** Vignette d'une ligne d'article ou d'ingrédient. */
    val thumbnail = 32.dp

    /** Plafond en grand texte (`ingredientLargeText`). */
    val thumbnailMax = 44.dp

    /** Coins d'une vignette de photo privée, qui remplit son carré (les photos standard sont détourées). */
    val thumbnailRadius = 8.dp

    /** Icône de rayon d'un produit sans photo : 70 % de la vignette. */
    const val MISSING_ICON_SHARE = 0.7f

    /** Article coché : photo atténuée, comme le libellé. */
    const val DIMMED_ALPHA = 0.5f
}

/**
 * Décodage des photos sous-échantillonné à la taille affichée, avec un cache en mémoire indexé par clé et taille.
 * Décodage synchrone : un fichier de 256 px se lit en quelques millisecondes, et la vignette s'affiche dès la première
 * image, sans place vide qui saute (les captures de test le voient aussi).
 */
object StandardPhotoLoader {
    // Une vignette de 96 dp en xxhdpi pèse 256 Ko décodée : 16 Mo tiennent un écran de photos et plus.
    private const val CACHE_BYTES = 16 * 1024 * 1024
    private val cache =
        object : LruCache<String, ImageBitmap>(CACHE_BYTES) {
            override fun sizeOf(
                key: String,
                value: ImageBitmap,
            ) = value.width * value.height * 4
        }

    /** Image décodée à [pixels] de côté au moins (jamais plus que le fichier), ou `null` si le fichier manque. */
    fun image(
        context: Context,
        key: String,
        pixels: Int,
    ): ImageBitmap? {
        val sample = sample(pixels)
        return cachedImage(key, pixels) ?: decode(context, key, sample)?.also { cache.put("$key@$sample", it) }
    }

    /** Image déjà décodée, sans rien lire ; même nom qu'iOS. */
    fun cachedImage(
        key: String,
        pixels: Int,
    ): ImageBitmap? = cache.get("$key@${sample(pixels)}")

    /** Puissance de 2 la plus grande qui garde au moins [pixels] : 1, 2 ou 4 pour un fichier de 256 px. */
    private fun sample(pixels: Int): Int {
        var sample = 1
        while (StandardPhotos.PIXEL_SIDE / (sample * 2) >= pixels.coerceAtLeast(1)) sample *= 2
        return sample
    }

    private fun decode(
        context: Context,
        key: String,
        sample: Int,
    ): ImageBitmap? =
        try {
            context.assets
                .open(StandardPhotos.asset(key))
                .use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                }?.asImageBitmap()
        } catch (_: IOException) {
            null
        }
}

/** Tamisage des photos en sombre (`kitchen.photo.dark` : luminosité −0,1, comme `.brightness(-0.1)` d'iOS). */
private val darkPhotoFilter = brightnessFilter(-0.1f)

/** Une petite vignette garde des coins arrondis, sans devenir un disque. */
private const val MAX_RADIUS_RATIO = 0.25f
private const val OFFSET_COLUMN = 4
private const val COLOR_MAX = 255f

/** Même effet que `.brightness` d'iOS : [amount], de −1 à 1, s'ajoute à chaque couleur. */
internal fun brightnessFilter(amount: Float): ColorFilter {
    val matrix = ColorMatrix()
    for (row in 0..2) matrix[row, OFFSET_COLUMN] = amount * COLOR_MAX
    return ColorFilter.colorMatrix(matrix)
}

/**
 * Photo standard d'un produit à une taille quelconque. Décorative ; tamisée en sombre. Absente du cache, elle est
 * décodée hors du fil principal et sa place reste réservée : rien ne saute.
 */
@Composable
fun StandardPhotoImage(
    key: String,
    side: Dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val pixels = with(LocalDensity.current) { side.roundToPx() }
    var loaded by remember(key, pixels) { mutableStateOf(StandardPhotoLoader.cachedImage(key, pixels)) }
    LaunchedEffect(key, pixels) {
        if (loaded == null) {
            loaded = withContext(Dispatchers.Default) { StandardPhotoLoader.image(context, key, pixels) }
        }
    }
    val image = loaded
    if (image == null) {
        Box(modifier.size(side))
        return
    }
    Image(
        bitmap = image,
        contentDescription = null,
        modifier = modifier.size(side),
        contentScale = ContentScale.Fit,
        filterQuality = FilterQuality.High,
        colorFilter = if (Kitchen.isDark) darkPhotoFilter else null,
    )
}

/** Un ingrédient qui a une photo standard : sa clé de photo et son nom. */
data class DishPhoto(
    val key: String,
    val name: String,
)

/**
 * Ingrédients d'une recette qui ont une photo standard (#182) : ceux qui composent la vignette du plat
 * (`kitchen.photo.dishComposite`), dans l'ordre de la recette, sans doublon de photo, au plus trois. Même nom qu'iOS.
 */
object DishPhotos {
    const val LIMIT = 3

    fun photos(
        ingredients: List<String>,
        key: (String) -> String? = StandardPhotos::key,
    ): List<DishPhoto> =
        ingredients
            .asSequence()
            .mapNotNull { name -> key(name)?.let { DishPhoto(it, name) } }
            .distinctBy { it.key }
            .take(LIMIT)
            .toList()

    /**
     * Lit le catalogue et décode les photos des vignettes de l'accueil et des menus. À appeler hors du fil
     * principal avant d'afficher les plats : la composition trouve alors tout en mémoire.
     */
    fun prepare(
        context: Context,
        density: Density,
        dishes: List<List<String>>,
    ) {
        val sides =
            listOf(
                Kitchen.Metrics.tonight,
                Kitchen.Metrics.weekStrip,
                Kitchen.Metrics.dishCard,
                Kitchen.Metrics.dishCardMax,
                Kitchen.Metrics.dayBand,
                Kitchen.Metrics.dayBandTile,
            )
        for (photos in dishes.map { photos(it) }) {
            photos.zip(compositeLayouts[photos.size].orEmpty()) { photo, place ->
                sides.forEach { side ->
                    StandardPhotoLoader.image(context, photo.key, with(density) { (side * place.size).roundToPx() })
                }
            }
        }
    }

    /** « Ingrédients principaux : courgettes, emmental râpé, œufs » ; `null` sans photo. */
    fun spoken(photos: List<DishPhoto>): String? =
        photos
            .takeIf { it.isNotEmpty() }
            ?.joinToString(", ", prefix = "Ingrédients principaux : ") { it.name.lowercase(Locale.FRENCH) }
}

/** Forme de la vignette d'un plat. */
enum class DishThumbnailShape {
    Rounded,

    /** Pastille ronde de la bande de la semaine. */
    Circle,
}

/** Positions et tailles relatives au côté, de la photo de devant à celle du fond (mêmes valeurs qu'iOS). */
private data class Place(
    val x: Float,
    val y: Float,
    val size: Float,
)

/** Cloche `noPhoto`, centrée dans la vignette. */
private const val NO_PHOTO_SCALE = 0.7f

private val compositeLayouts =
    mapOf(
        1 to listOf(Place(0.1f, 0.1f, 0.8f)),
        2 to listOf(Place(-0.06f, 0.04f, 0.72f), Place(0.46f, 0.44f, 0.62f)),
        3 to listOf(Place(-0.08f, 0.16f, 0.7f), Place(0.5f, -0.06f, 0.56f), Place(0.46f, 0.52f, 0.56f)),
    )

/**
 * Vignette d'un plat (`DishThumbnail`). [image], la photo du plat donnée par la recette (#182), la remplit ; sans elle,
 * ou tant qu'elle n'est pas là (téléchargement, échec, hors connexion, accès perdu), la vignette est composée des
 * ingrédients principaux qui ont une photo (au plus trois), sans marque dans le coin : l'en-tête de recette le dit en
 * légende, et le lecteur d'écran l'annonce. Une seule photo est montrée seule ; sans photo, l'illustration `noPhoto`
 * (cloche) sur `band`. Fond `photoBackdrop`, où les photos se fondent en clair ; il est déjà tamisé en sombre.
 * [announces] : annonce « Ingrédients principaux : … » ; sinon décorative (la carte porte le nom du plat).
 */
@Composable
fun DishThumbnail(
    photos: List<DishPhoto>,
    size: Dp,
    modifier: Modifier = Modifier,
    shape: DishThumbnailShape = DishThumbnailShape.Rounded,
    announces: Boolean = false,
    image: MenuImage? = null,
) {
    val clip = shape.clip(size)
    if (image == null) {
        CompositeThumbnail(photos, size, clip, modifier, announces)
    } else {
        MenuImageThumbnail(image, size, clip, modifier) {
            CompositeThumbnail(photos, size, clip, modifier, announces)
        }
    }
}

private fun DishThumbnailShape.clip(size: Dp): Shape =
    when (this) {
        DishThumbnailShape.Rounded -> RoundedCornerShape(minOf(Kitchen.Radius.photo, size * MAX_RADIUS_RATIO))
        DishThumbnailShape.Circle -> CircleShape
    }

@Composable
private fun CompositeThumbnail(
    photos: List<DishPhoto>,
    size: Dp,
    clip: Shape,
    modifier: Modifier,
    announces: Boolean,
) {
    val colors = Kitchen.colors
    val label = DishPhotos.spoken(photos) ?: "Pas de photo"
    Box(
        modifier
            .size(size)
            .clip(clip)
            .background(if (photos.isEmpty()) colors.band else colors.photoBackdrop)
            .clearAndSetSemantics {
                if (announces) {
                    contentDescription = label
                    role = Role.Image
                }
            },
    ) {
        if (photos.isEmpty()) {
            KitchenIllustration(
                KitchenIllustrations.NoPhoto,
                Modifier.align(Alignment.Center).size(size * NO_PHOTO_SCALE),
            )
        } else {
            val places = compositeLayouts[photos.size].orEmpty()
            // Du fond vers l'avant : la première photo de la recette est dessinée en dernier, devant les autres.
            photos.zip(places).asReversed().forEach { (photo, place) ->
                StandardPhotoImage(
                    photo.key,
                    size * place.size,
                    Modifier.offset(size * place.x, size * place.y),
                )
            }
        }
    }
}

/** Illustrations de la cuisine (`kitchen.illustration`), en variantes claire et sombre. */
enum class KitchenIllustrations(
    internal val light: Int,
    internal val dark: Int,
) {
    Home(R.drawable.kitchen_home_light, R.drawable.kitchen_home_dark),
    NoPhoto(R.drawable.kitchen_no_photo_light, R.drawable.kitchen_no_photo_dark),
    FreeEvening(R.drawable.kitchen_free_evening_light, R.drawable.kitchen_free_evening_dark),
    EmptyCalendar(R.drawable.kitchen_empty_calendar_light, R.drawable.kitchen_empty_calendar_dark),
    RecipeDone(R.drawable.kitchen_recipe_done_light, R.drawable.kitchen_recipe_done_dark),

    // Paniers du mois, puis accessoires de fête (#285) : voir [KitchenBasket].
    BasketJanuary(R.drawable.kitchen_basket_january_light, R.drawable.kitchen_basket_january_dark),
    BasketFebruary(R.drawable.kitchen_basket_february_light, R.drawable.kitchen_basket_february_dark),
    BasketMarch(R.drawable.kitchen_basket_march_light, R.drawable.kitchen_basket_march_dark),
    BasketApril(R.drawable.kitchen_basket_april_light, R.drawable.kitchen_basket_april_dark),
    BasketMay(R.drawable.kitchen_basket_may_light, R.drawable.kitchen_basket_may_dark),
    BasketJune(R.drawable.kitchen_basket_june_light, R.drawable.kitchen_basket_june_dark),
    BasketJuly(R.drawable.kitchen_basket_july_light, R.drawable.kitchen_basket_july_dark),
    BasketAugust(R.drawable.kitchen_basket_august_light, R.drawable.kitchen_basket_august_dark),
    BasketSeptember(R.drawable.kitchen_basket_september_light, R.drawable.kitchen_basket_september_dark),
    BasketOctober(R.drawable.kitchen_basket_october_light, R.drawable.kitchen_basket_october_dark),
    BasketNovember(R.drawable.kitchen_basket_november_light, R.drawable.kitchen_basket_november_dark),
    BasketDecember(R.drawable.kitchen_basket_december_light, R.drawable.kitchen_basket_december_dark),
    BasketEpiphany(R.drawable.kitchen_basket_epiphany_light, R.drawable.kitchen_basket_epiphany_dark),
    BasketValentine(R.drawable.kitchen_basket_valentine_light, R.drawable.kitchen_basket_valentine_dark),
    BasketEaster(R.drawable.kitchen_basket_easter_light, R.drawable.kitchen_basket_easter_dark),
    BasketBastilleDay(R.drawable.kitchen_basket_bastille_day_light, R.drawable.kitchen_basket_bastille_day_dark),
    BasketHalloween(R.drawable.kitchen_basket_halloween_light, R.drawable.kitchen_basket_halloween_dark),
}

/** Illustration décorative, dans la variante du thème (claire ou sombre). */
@Composable
fun KitchenIllustration(
    illustration: KitchenIllustrations,
    modifier: Modifier = Modifier,
) {
    Image(
        painter = painterResource(if (Kitchen.isDark) illustration.dark else illustration.light),
        contentDescription = null,
        modifier = modifier,
        contentScale = ContentScale.Fit,
    )
}
