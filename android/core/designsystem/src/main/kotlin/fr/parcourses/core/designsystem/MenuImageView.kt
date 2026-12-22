@file:Suppress("MatchingDeclarationName") // Même nom de fichier qu’iOS ; l’état n’est qu’un détail.

package fr.parcourses.core.designsystem

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.MenuImageCache.Variant
import fr.parcourses.core.model.MenuImage
import kotlinx.coroutines.flow.first

/** Où en est la photo : [Failed] aussi sans cache, sans photo ou avec un identifiant illisible. */
internal sealed interface MenuImageState {
    data object Loading : MenuImageState

    data object Failed : MenuImageState

    data class Loaded(
        val image: ImageBitmap,
    ) : MenuImageState
}

/**
 * Photo [photo] à au moins [pixels] de large, lue puis téléchargée. En échec, elle revient d'elle-même quand le
 * préchargement l'a reçue (réseau retrouvé) ; elle disparaît quand son compte se ferme ou perd l'accès.
 */
@Composable
internal fun rememberMenuImage(
    photo: MenuImage?,
    variant: Variant,
    pixels: Int,
): State<MenuImageState> {
    val cache = LocalMenuImages.current
    val generation = cache?.generation
    val state =
        remember(cache, generation, photo, variant, pixels) {
            val known = photo?.let { cache?.remembered(it, variant, pixels) }
            mutableStateOf(
                when {
                    known != null -> MenuImageState.Loaded(known)
                    cache == null || photo?.hash == null -> MenuImageState.Failed
                    else -> MenuImageState.Loading
                },
            )
        }
    LaunchedEffect(state) {
        if (cache == null || photo?.hash == null || state.value is MenuImageState.Loaded) return@LaunchedEffect
        var arrivals = cache.arrivals
        var image = cache.image(photo, variant, pixels)
        while (image == null) {
            state.value = MenuImageState.Failed
            arrivals = snapshotFlow { cache.arrivals }.first { it != arrivals }
            image = cache.stored(photo, variant, pixels)
        }
        state.value = MenuImageState.Loaded(image)
    }
    return state
}

/**
 * Vignette décorative d'une photo privée (#182), carrée ; [fallback] pendant le téléchargement, en échec, hors
 * connexion ou sans accès.
 */
@Composable
fun MenuImageThumbnail(
    photo: MenuImage?,
    side: Dp,
    shape: Shape,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false,
    fallback: @Composable () -> Unit,
) {
    val pixels = with(LocalDensity.current) { side.roundToPx() }
    val state by rememberMenuImage(photo, Variant.Thumb, pixels)
    val loaded = state as? MenuImageState.Loaded
    if (loaded == null) {
        fallback()
        return
    }
    Image(
        bitmap = loaded.image,
        contentDescription = null,
        modifier =
            modifier
                .size(side)
                .clip(shape)
                .alpha(if (dimmed) PhotoMetrics.DIMMED_ALPHA else 1f)
                .testTag(TAG_MENU_THUMBNAIL),
        contentScale = ContentScale.Crop,
        filterQuality = FilterQuality.High,
        colorFilter = if (Kitchen.isDark) darkMenuImageFilter else null,
    )
}

/**
 * Grande photo du plat ou d'une étape (#182), sur toute la largeur, au ratio de la photo borné de 4:3 à 16:9. Sa place
 * est réservée pendant le téléchargement ; en échec, hors connexion ou sans accès : [fallback]. Un appui l'agrandit,
 * avec sa légende et sa provenance. Même nom qu'iOS.
 */
@Composable
fun MenuImageView(
    photo: MenuImage,
    label: String,
    modifier: Modifier = Modifier,
    fallback: @Composable () -> Unit = {},
) {
    val state by rememberMenuImage(photo, Variant.Full, LocalResources.current.displayMetrics.widthPixels)
    // Accès perdu ou compte changé : la photo agrandie se ferme et ne se rouvre pas d'elle-même.
    var enlarged by rememberSaveable(photo.identifier, LocalMenuImages.current?.generation) { mutableStateOf(false) }
    val frame =
        modifier
            .fillMaxWidth()
            .aspectRatio(photo.boundedRatio())
            .clip(RoundedCornerShape(Kitchen.Radius.photo))
    when (val current = state) {
        MenuImageState.Failed -> {
            fallback()
        }

        MenuImageState.Loading -> {
            KitchenTheme { Box(frame.background(Kitchen.colors.band)) }
        }

        is MenuImageState.Loaded -> {
            val spoken = photo.spoken(label)
            Box(
                frame
                    .clickable(onClickLabel = "Agrandir", role = Role.Button) { enlarged = true }
                    .semantics { contentDescription = spoken }
                    .testTag(TAG_MENU_IMAGE),
            ) {
                Image(
                    bitmap = current.image,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    colorFilter = if (Kitchen.isDark) darkMenuImageFilter else null,
                )
                EnlargeMark(Modifier.align(Alignment.BottomEnd))
            }
            if (enlarged) MenuImageEnlargement(photo, label, current.image) { enlarged = false }
        }
    }
}

/** Flèches dans le coin de la photo : elle s'agrandit. */
@Composable
private fun EnlargeMark(modifier: Modifier) =
    Box(
        modifier
            .padding(10.dp)
            .size(32.dp)
            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(9.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(KitchenIcons.enlarge, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
    }

/** « Photo : » suivi de la légende, sinon du nom du plat ou de l'étape. */
internal fun MenuImage.spoken(label: String) = "Photo : ${caption ?: label}"

/** Largeur sur hauteur, bornée pour garder la fiche lisible. */
internal fun MenuImage.boundedRatio(): Float =
    if (width > 0 && height > 0) {
        (width.toFloat() / height).coerceIn(MIN_RATIO, MAX_RATIO)
    } else {
        DEFAULT_RATIO
    }

private const val MIN_RATIO = 4f / 3f
private const val MAX_RATIO = 16f / 9f
private const val DEFAULT_RATIO = 3f / 2f

/** Tamisage en sombre des photos de recette, comme `.brightness(-0.08)` d'iOS. */
internal val darkMenuImageFilter = brightnessFilter(-0.08f)

const val TAG_MENU_IMAGE = "menuImage"
const val TAG_MENU_THUMBNAIL = "menuThumbnail"
