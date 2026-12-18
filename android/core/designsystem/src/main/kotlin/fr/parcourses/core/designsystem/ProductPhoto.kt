package fr.parcourses.core.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Tailles des photos (jetons `kitchen.photo` de #202), mêmes valeurs qu'iOS (`PhotoMetrics`). */
object PhotoMetrics {
    /** Vignette d'une ligne d'article ou d'ingrédient. */
    val thumbnail = 32.dp

    /** Plafond en grand texte (`ingredientLargeText`). */
    val thumbnailMax = 44.dp

    /** Icône de rayon d'un produit sans photo : 70 % de la vignette. */
    const val MISSING_ICON_SHARE = 0.7f

    /** Article coché : photo atténuée, comme le libellé. */
    const val DIMMED_ALPHA = 0.5f
}

/**
 * Photo standard d'un produit, sinon l'icône de son rayon, à la même taille pour garder l'alignement (#182). Décorative :
 * le nom du produit est lu à côté. En sombre, la photo est tamisée. Suit la taille du texte, jusqu'à
 * [PhotoMetrics.thumbnailMax]. Même nom et même règle qu'iOS (`ProductPhoto`).
 */
@Composable
fun ProductPhoto(
    photoKey: String?,
    aisleId: String,
    tint: Color,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false,
) {
    val side = productPhotoSide()
    Box(
        modifier
            .size(side)
            .alpha(if (dimmed) PhotoMetrics.DIMMED_ALPHA else 1f),
        contentAlignment = Alignment.Center,
    ) {
        if (photoKey != null) {
            // Étiquettes sur ce qui est dessiné. Image et icône sans description : TalkBack n'en lit rien.
            StandardPhotoImage(photoKey, side, Modifier.testTag("$TAG_PRODUCT_PHOTO.$photoKey"))
        } else {
            Icon(
                painterResource(categoryIcon(aisleId)),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(side * PhotoMetrics.MISSING_ICON_SHARE).testTag("$TAG_PRODUCT_AISLE.$aisleId"),
            )
        }
    }
}

/**
 * Vignette d'une ligne d'article (#182), entre la case et le libellé : photo standard du libellé, sinon icône du rayon.
 * Masquée en très grand texte : à côté de la case, elle prendrait au libellé la largeur qui lui évite de couper ses
 * mots. Comme `ItemLine.photo` d'iOS.
 */
@Composable
fun ItemPhoto(
    label: String,
    aisleId: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
) {
    if (isLargeText()) return
    ProductPhoto(StandardPhotos.key(label), aisleId, Ticket.colors.inkMuted, modifier, dimmed = checked)
}

/** Côté de la vignette : 32 dp à la taille de texte par défaut, agrandi avec le texte, 44 dp au plus. */
@Composable
private fun productPhotoSide(): Dp =
    (PhotoMetrics.thumbnail * LocalDensity.current.fontScale).coerceAtMost(PhotoMetrics.thumbnailMax)

/** Préfixes des étiquettes de test : photo d'une clé, ou icône d'un rayon. */
const val TAG_PRODUCT_PHOTO = "product-photo"
const val TAG_PRODUCT_AISLE = "product-aisle"
