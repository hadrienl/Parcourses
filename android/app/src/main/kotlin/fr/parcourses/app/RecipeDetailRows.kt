package fr.parcourses.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.IngredientPhoto
import fr.parcourses.core.designsystem.IngredientPhotoMenu
import fr.parcourses.core.designsystem.MenuImageView
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.photoLongPress
import fr.parcourses.core.model.MenuImage
import java.text.NumberFormat
import java.time.format.DateTimeFormatter
import java.util.Locale

// En-tête et lignes de la recette ouverte depuis la liste de courses (#181), en lecture seule.

@Composable
internal fun ShoppingRecipeHeader(
    recipe: RecipeView,
    close: () -> Unit,
    showClose: Boolean = true,
) {
    Row(Modifier.fillMaxWidth().padding(start = TicketDimens.spaceM, end = 4.dp, bottom = TicketDimens.spaceXs)) {
        Column(Modifier.weight(1f)) {
            Text(
                recipe.name,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                listOfNotNull(
                    recipe.date
                        ?.format(DateTimeFormatter.ofPattern("EEEE d MMM", Locale.FRENCH))
                        ?.replaceFirstChar { it.titlecase(Locale.FRENCH) },
                    recipe.servings?.let { stringResource(R.string.recipe_servings, formatServings(it)) }
                        ?: stringResource(R.string.recipe_servings_unknown),
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            RecipeTimeChips(recipe.times)
        }
        if (showClose) {
            IconButton(onClick = close) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.recipe_close))
            }
        }
    }
}

private fun formatServings(value: Double) = NumberFormat.getNumberInstance(Locale.FRENCH).format(value)

@Composable
internal fun SectionHeader(title: String) =
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = TicketDimens.spaceM, bottom = 4.dp)
                .semantics { heading() },
    )

@Composable
internal fun IngredientRow(
    name: String,
    quantity: String,
    spoken: String,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
    image: MenuImage? = null,
) = IngredientPhotoMenu(name, image) { actions ->
    // Ingrédient consulté : graisse et repère « ▸ », pas la seule couleur.
    val weight = if (highlighted) FontWeight.Bold else null
    val nameText = @Composable {
        Text(if (highlighted) "▸ $name" else name, style = MaterialTheme.typography.bodyLarge, fontWeight = weight)
    }
    val quantityText = @Composable {
        Text(
            quantity,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = weight,
            color = MaterialTheme.colorScheme.run { if (highlighted) onSurface else onSurfaceVariant },
        )
    }
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier
            .fillMaxWidth()
            .then(
                if (highlighted) {
                    Modifier.background(accent.copy(alpha = 0.10f), RoundedCornerShape(TicketDimens.radius))
                } else {
                    Modifier
                },
            ).heightIn(min = TicketDimens.touchMin)
            .photoLongPress(actions.onLongClick)
            .semantics(mergeDescendants = true) {
                contentDescription = spoken
                if (actions.custom.isNotEmpty()) customActions = actions.custom
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Vignette du produit (#182), sauf pour l'ingrédient consulté, comme sur iOS.
        val photo: (@Composable () -> Unit)? =
            if (highlighted) {
                null
            } else {
                {
                    IngredientPhoto(name, image, MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        // Texte agrandi : la vignette passe au-dessus du nom, la quantité dessous ; le nom garde toute la largeur.
        if (LocalDensity.current.fontScale >= LARGE_FONT) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                photo?.invoke()
                nameText()
                quantityText()
            }
        } else {
            if (photo != null) {
                photo()
                Spacer(Modifier.width(PHOTO_GAP))
            }
            Box(Modifier.weight(1f)) { nameText() }
            Spacer(Modifier.width(TicketDimens.spaceXs))
            quantityText()
        }
    }
}

private const val LARGE_FONT = 1.3f

/** Écart entre la vignette et le nom (12 pt sur iOS). */
private val PHOTO_GAP = 12.dp

@Composable
internal fun StepRow(
    number: Int,
    total: Int,
    text: String,
    modifier: Modifier = Modifier,
) {
    val spoken = stringResource(R.string.recipe_step_a11y, number, total, text)
    Column(
        modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .heightIn(min = TicketDimens.touchMin)
            .semantics(mergeDescendants = true) { contentDescription = spoken }
            .padding(TicketDimens.spaceXs),
    ) {
        Text(
            stringResource(R.string.recipe_step, number),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Photo de l'étape [index] (à partir de 0), sous son texte ; rien si elle ne peut pas être lue (#182). */
@Composable
internal fun StepPhoto(
    index: Int,
    image: MenuImage,
    modifier: Modifier = Modifier,
) = MenuImageView(image, stringResource(R.string.recipe_step, index + 1), modifier)

/** L'écran reste allumé pendant qu'on cuisine (même mécanisme que le mode courses). */
@Composable
internal fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, enabled) {
        view.keepScreenOn = enabled
        onDispose { view.keepScreenOn = false }
    }
}
