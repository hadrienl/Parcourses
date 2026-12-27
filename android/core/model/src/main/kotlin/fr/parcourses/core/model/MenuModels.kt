package fr.parcourses.core.model

import java.time.LocalDate

/**
 * Recette d'un plat des menus (contrats `menu-recipe-v1` et `v2`), réduite à ce que montrent l'accueil et les menus.
 * Mêmes noms qu'iOS (`MenuRecipe`). La recette complète reste lue dans l'instantané par la fiche recette.
 */
data class MenuRecipe(
    val name: String,
    /** Noms des ingrédients (`recipeIngredient[].name`), dans l'ordre de la recette. */
    val ingredients: List<String> = emptyList(),
    /** Temps de la recette (#225) : total de la ligne d'informations, puce « À lancer la veille ». */
    val times: RecipeTimes = RecipeTimes.of(null, null, null),
    /** `totalTime` tel qu'écrit dans la recette ; sans lui, le total n'est qu'une somme (vue jour). */
    val totalTime: String? = null,
    /** Nombre d'étapes (`recipeInstructions`), pour « Cuisiné ». */
    val stepCount: Int = 0,
    /** Photo du plat (#182), absente d'une recette v1. */
    val image: MenuImage? = null,
    /** Toutes les photos de la recette, plat, ingrédients et étapes : à précharger. */
    val images: List<MenuImage> = emptyList(),
)

/** Un plat prévu dans un calendrier de menus. Mêmes noms qu'iOS (`MenuEntry`). */
data class MenuEntry(
    val id: String,
    val calendarId: String,
    /** Jour au format des menus (`yyyy-MM-dd`). */
    val date: String,
    val position: Int,
    val servings: Double?,
    val recipe: MenuRecipe,
    val ready: Boolean = false,
    val shoppingOutdated: Boolean = false,
    /** +1 à chaque modification de l'entrée (#184). */
    val revision: Long = 1,
    /** Favori dont le contenu est celui de ce plat (#235), calculé par le serveur sur la recette entière. */
    val favoriteId: String? = null,
) {
    /** Le plat vu par le rappel « à lancer la veille » ; `null` sans date lisible. */
    fun startEntry(): RecipeStart.Entry? =
        runCatching { LocalDate.parse(date) }
            .getOrNull()
            ?.let { RecipeStart.Entry(id, it, recipe.name, recipe.times) }
}

/**
 * Recette favorite (#235) : copie privée et immuable d'une recette, avec son propre identifiant, indépendante du
 * calendrier et du plat d'origine. Mêmes noms qu'iOS (`MenuFavorite`).
 */
data class MenuFavorite(
    val id: String,
    val recipe: MenuRecipe,
    val servings: Double?,
    /** Date d'enregistrement, telle qu'envoyée par le serveur (ISO 8601). */
    val createdAt: String,
) {
    /**
     * Le favori présenté comme un plat : identifiant du favori (ses coches lui sont propres), aucun calendrier,
     * révision 0.
     */
    val menuEntry: MenuEntry
        get() =
            MenuEntry(
                id = id,
                calendarId = NO_CALENDAR,
                date = createdAt.take(DAY_LENGTH),
                position = 0,
                servings = servings,
                recipe = recipe,
                revision = REVISION,
                favoriteId = id,
            )

    companion object {
        /** Favoris par compte au plus (`favorite_limit` du serveur). */
        const val LIMIT = 200

        /** Refus du serveur au-delà de [LIMIT]. */
        const val LIMIT_CODE = "favorite_limit"

        /** Calendrier d'un favori ouvert en cuisine : aucun. */
        const val NO_CALENDAR = "00000000-0000-0000-0000-000000000000"

        /** Révision d'une copie, jamais modifiée ; celle d'un plat commence à 1. */
        const val REVISION = 0L

        private const val DAY_LENGTH = 10
    }
}

/** Calendrier de menus. Mêmes noms qu'iOS. */
data class MenuCalendar(
    val id: String,
    val name: String,
    /** `owner`, `editor` ou `viewer`. */
    val role: String,
    /** Premier jour proposé pour les prochaines courses (`yyyy-MM-dd`). */
    val suggestedStart: String? = null,
    /** Compte du propriétaire (#173) ; `null` dans un cache antérieur. */
    val ownerId: String? = null,
) {
    val isOwner get() = role == "owner"
    val canWrite get() = isOwner || role == "editor"
}

/** Courses préparées pour une période d'un calendrier. */
data class MenuBatch(
    val id: String,
    val calendarId: String,
    /** `null` : liste supprimée, ou pas lisible par ce compte. */
    val listId: String?,
    val startDate: String,
    val endDate: String,
    val completedAt: String? = null,
)

/** Invitation à rejoindre un calendrier. */
data class MenuInvitation(
    val id: String,
    val name: String,
    /** Propriétaire du calendrier, qui invite (#173) : « Bloquer {prénom} ». */
    val ownerId: String? = null,
    val ownerName: String? = null,
)

/** Menus reçus du serveur, ou relus dans le cache de l'appareil. */
data class MenuSnapshot(
    val calendars: List<MenuCalendar> = emptyList(),
    val entries: List<MenuEntry> = emptyList(),
    val batches: List<MenuBatch> = emptyList(),
    val invitations: List<MenuInvitation> = emptyList(),
    /** Recettes favorites du compte (#235), de la plus récente à la plus ancienne. */
    val favorites: List<MenuFavorite> = emptyList(),
    /** Mes agents connectés (#385) ; `null` : inconnus (ancien cache ou ancien serveur). */
    val agents: List<MenuAgent>? = null,
)
