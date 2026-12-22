package fr.parcourses.feature.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.DishThumbnail
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenButton
import fr.parcourses.core.designsystem.KitchenButtonKind
import fr.parcourses.core.designsystem.KitchenIcons
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.isLargeText
import fr.parcourses.core.designsystem.kitchenCard
import fr.parcourses.core.model.MenuFavorite

/**
 * Carte d'un favori dans le carnet : vignette de côté [photo], cœur plein, nom, durée et parts, aperçu des ingrédients.
 * Même nom qu'iOS.
 */
@Composable
internal fun RecipeFavoriteCard(
    favorite: MenuFavorite,
    photo: Dp,
    photosReady: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Kitchen.colors
    val recipe = favorite.recipe
    val photos = remember(favorite, photosReady) { homePhotos(favorite.menuEntry, photosReady) }
    Column(
        modifier
            .kitchenCard()
            .clickable(onClick = onOpen)
            .padding(TicketDimens.spaceXs)
            .testTag("$TAG_FAVORITE_CARD.${recipe.name}")
            .clearAndSetSemantics {
                contentDescription = RecipeFavoriteText.spoken(favorite)
                role = Role.Button
                onClick("Ouvrir la recette enregistrée") {
                    onOpen()
                    true
                }
            },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.padding(bottom = 4.dp)) {
            DishThumbnail(photos, photo, image = recipe.image)
            // Vignette réduite en très grand texte : le cœur en cacherait une bonne part.
            if (!isLargeText()) {
                Icon(
                    KitchenIcons.favorite,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier =
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .background(colors.card, CircleShape)
                            .padding(6.dp)
                            .size(16.dp),
                )
            }
        }
        Text(recipe.name, style = Kitchen.Type.dishName, color = colors.ink)
        Text(RecipeFavoriteText.meta(favorite), style = Kitchen.Type.meta, color = colors.inkMuted)
        val ingredients = RecipeFavoriteText.ingredients(recipe)
        if (ingredients.isNotEmpty()) Text(ingredients, style = Kitchen.Type.meta, color = colors.inkMuted)
    }
}

/** Aucun favori : comment en ajouter, et l'accès à toutes les recettes. */
@Composable
internal fun FavoritesEmpty(onAll: () -> Unit) {
    val colors = Kitchen.colors
    Column(
        Modifier.fillMaxWidth().padding(top = TicketDimens.spaceL).testTag(TAG_FAVORITES_EMPTY),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
    ) {
        Icon(KitchenIcons.favoriteOff, contentDescription = null, Modifier.size(48.dp), tint = colors.accent)
        Text(
            "Pas encore de favori",
            style = Kitchen.Type.sectionTitle,
            color = colors.ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            "Touchez le cœur d’une recette pour la garder ici, même quand elle n’est plus au menu.",
            style = Kitchen.Type.meta,
            color = colors.inkMuted,
            textAlign = TextAlign.Center,
        )
        KitchenButton(
            "Voir toutes les recettes",
            onClick = onAll,
            kind = KitchenButtonKind.Tonal,
            modifier = Modifier.fillMaxWidth().testTag("$TAG_FAVORITES_EMPTY.all"),
        )
    }
}

internal const val TAG_FAVORITE_CARD = "favoriteCard"
internal const val TAG_FAVORITES_EMPTY = "recipeBookFavoritesEmpty"
