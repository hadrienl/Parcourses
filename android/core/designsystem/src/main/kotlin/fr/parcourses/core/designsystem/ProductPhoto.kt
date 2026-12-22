package fr.parcourses.core.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import fr.parcourses.core.model.MenuImage

/**
 * Photo standard d'un produit, sinon l'icône de son rayon, à la même taille pour garder l'alignement (#182).
 * Décorative : le nom du produit est lu à côté. En sombre, la photo est tamisée. Suit la taille du texte, jusqu'à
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
 * Vignette d'un ingrédient de recette (#182) : [image], la photo donnée par la recette, sinon celle de [ProductPhoto]
 * pour son nom, à la même taille.
 */
@Composable
fun IngredientPhoto(
    name: String,
    image: MenuImage?,
    tint: Color,
    dimmed: Boolean = false,
) {
    val standard = @Composable {
        ProductPhoto(StandardPhotos.key(name), StandardPhotos.aisle(name), tint, dimmed = dimmed)
    }
    if (image == null) {
        standard()
    } else {
        val shape = RoundedCornerShape(PhotoMetrics.thumbnailRadius)
        MenuImageThumbnail(image, productPhotoSide(), shape, dimmed = dimmed) { standard() }
    }
}

/**
 * Vignette d'une ligne d'article (#182), entre la case et le libellé : photo standard du libellé, sinon icône du rayon.
 * Masquée aux tailles d'accessibilité seulement, comme `ItemLine.photo` d'iOS : à côté de la case, elle prendrait au
 * libellé la largeur qui lui évite de couper ses mots.
 */
@Composable
fun ItemPhoto(
    label: String,
    aisleId: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
) {
    if (LocalDensity.current.fontScale >= ACCESSIBILITY_TEXT_SCALE) return
    ProductPhoto(StandardPhotos.key(label), aisleId, Ticket.colors.inkMuted, modifier, dimmed = checked)
}

/** Côté de la vignette : 32 dp à la taille de texte par défaut, agrandi avec le texte, 44 dp au plus. */
@Composable
private fun productPhotoSide(): Dp =
    (PhotoMetrics.thumbnail * LocalDensity.current.fontScale).coerceAtMost(PhotoMetrics.thumbnailMax)

/** Préfixes des étiquettes de test : photo d'une clé, ou icône d'un rayon. */
const val TAG_PRODUCT_PHOTO = "product-photo"
const val TAG_PRODUCT_AISLE = "product-aisle"

/**
 * Première taille d'accessibilité d'iOS (AX1 : texte courant à 28 pt au lieu de 17), rapportée à l'échelle de police
 * d'Android : 130 % et 150 % gardent la vignette, 180 % et 200 % la masquent.
 */
const val ACCESSIBILITY_TEXT_SCALE = 1.65f
