package fr.parcourses.feature.lists

import fr.parcourses.core.designsystem.DishPhoto
import fr.parcourses.core.designsystem.DishPhotos
import fr.parcourses.core.model.MenuEntry
import java.text.Normalizer
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Filtre du carnet : « Favoris · n » (#235, d'office), « Cette semaine · n », « Prêtes », « Déjà cuisinées »… */
enum class RecipeBookFilter(
    val title: String,
) {
    /** Copies privées enregistrées par le compte, tous calendriers confondus. */
    Favorites("Favoris"),
    ThisWeek("Cette semaine"),
    Ready("Prêtes"),
    Cooked("Déjà cuisinées"),
    All("Toutes"),
}

/** Une recette du carnet : tous ses jours prévus dans le calendrier, réunis par nom. */
data class RecipeBookItem(
    /** Nom normalisé (sans casse ni accents), clé de regroupement. */
    val id: String,
    /** Jours prévus, dans l'ordre du calendrier. */
    val entries: List<MenuEntry>,
    /** Prochain jour prévu, aujourd'hui compris ; `null` si tous sont passés. */
    val next: MenuEntry?,
    /** Toutes les étapes cochées sur ce téléphone pour l'un des jours (`RecipeProgressStore.cookedEntryIds`). */
    val cooked: Boolean,
) {
    /** Jour ouvert par un appui : le dernier prévu, conformément à la conception du carnet. */
    val entry: MenuEntry get() = entries.last()
}

/** Pastille de jour d'une carte du carnet : « Aujourd'hui », « Jeu. », « 12 déc. ». */
data class RecipeBookTag(
    val text: String,
    val spoken: String,
    val kind: Kind,
) {
    enum class Kind {
        /** Prévue, courses faites (`herbContainer`). */
        Ready,

        /** Prévue, courses à faire (`saffronContainer`). */
        ToBuy,

        /** Plus prévue : dernier jour passé (`inkMuted`, sans fond). */
        Past,
    }
}

/**
 * Carnet de recettes (#202, lot 3 ; Android #226) : les recettes des menus d'un calendrier, réunies par nom, sans
 * changement côté serveur. Fonctions pures, mêmes noms et mêmes règles qu'iOS (`RecipeBookIndex`).
 */
object RecipeBookIndex {
    /** Au-delà, le jour abrégé (« Jeu. ») désignerait aussi la semaine suivante. */
    private const val WEEKDAY_TAG_DAYS = 6L

    private val accents = Regex("\\p{Mn}+")
    private val weekday = format("EEEE")
    private val shortWeekday = format("EEE")
    private val dayAndMonth = format("d MMMM")
    private val dayAndShortMonth = format("d MMM")

    /** Clé de regroupement et de recherche : sans casse, sans accents, espaces réduits. */
    fun key(text: String): String =
        Normalizer
            .normalize(text, Normalizer.Form.NFD)
            .replace(accents, "")
            .lowercase(HomeSummary.locale)
            .split(*blanks(text))
            .filter { it.isNotEmpty() }
            .joinToString(" ")

    /**
     * Recettes de [entries], réunies par nom. Ordre : d'abord celles encore prévues, par prochain jour ; puis les
     * passées, de la plus récente à la plus ancienne.
     */
    fun items(
        entries: List<MenuEntry>,
        cooked: Set<String>,
        today: LocalDate,
    ): List<RecipeBookItem> {
        val day = HomeSummary.dayString(today)
        val (planned, past) =
            entries
                .groupBy { key(it.recipe.name) }
                .map { (id, group) ->
                    val sorted = group.sortedWith(MenuWeek.calendarOrder)
                    RecipeBookItem(id, sorted, sorted.find { it.date >= day }, sorted.any { it.id in cooked })
                }.partition { it.next != null }
        val order =
            compareBy<RecipeBookItem, MenuEntry>(
                MenuWeek.calendarOrder,
            ) { it.next ?: it.entry }.thenBy { it.id }
        return planned.sortedWith(order) + past.sortedWith(order.reversed())
    }

    /**
     * Recettes retenues par le filtre. « Cette semaine » : un jour prévu dans la semaine de [today], du lundi au
     * dimanche ; « Prêtes » : prochain jour prévu, courses faites.
     */
    fun filter(
        items: List<RecipeBookItem>,
        filter: RecipeBookFilter,
        today: LocalDate,
    ): List<RecipeBookItem> {
        val monday = MenuWeek.start(of = today)
        val week = HomeSummary.dayString(monday)..HomeSummary.dayString(monday.plusDays(MenuWeek.DAYS - 1))
        return when (filter) {
            // Les favoris sont des copies (`MenuSnapshot.favorites`) ; ici, les plats du calendrier en favori.
            RecipeBookFilter.Favorites -> items.filter { item -> item.entries.any { it.favoriteId != null } }

            RecipeBookFilter.ThisWeek -> items.filter { item -> item.entries.any { it.date in week } }

            RecipeBookFilter.Ready -> items.filter { it.next?.ready == true }

            RecipeBookFilter.Cooked -> items.filter { it.cooked }

            RecipeBookFilter.All -> items
        }
    }

    /** Recherche dans le nom de la recette et dans ses ingrédients, sans casse ni accents. */
    fun search(
        items: List<RecipeBookItem>,
        query: String,
    ): List<RecipeBookItem> {
        val needle = key(query)
        if (needle.isEmpty()) return items
        // Tous les jours de la recette : un autre jour peut porter d'autres ingrédients (autre agent, autre version).
        return items.filter { item ->
            needle in item.id || item.entries.any { day -> day.recipe.ingredients.any { needle in key(it) } }
        }
    }

    /**
     * Pastille de jour : « Aujourd'hui » ; jour abrégé (« Jeu. ») dans les six jours ; sinon « 12 déc. ». Une recette
     * qui n'est plus prévue n'en a que si elle n'a pas été cuisinée (sinon « Cuisiné » suffit).
     */
    fun tag(
        item: RecipeBookItem,
        today: LocalDate,
    ): RecipeBookTag? {
        val next = item.next
        val date = MenuWeek.date((next ?: item.entry).date)
        val kind = if (next?.ready == true) RecipeBookTag.Kind.Ready else RecipeBookTag.Kind.ToBuy
        return when {
            date == null -> {
                null
            }

            next == null -> {
                RecipeBookTag(
                    "Le ${date.format(dayAndShortMonth)}",
                    "dernière fois le ${date.format(dayAndMonth)}",
                    RecipeBookTag.Kind.Past,
                ).takeUnless { item.cooked }
            }

            date == today -> {
                RecipeBookTag("Aujourd'hui", "prévue aujourd'hui", kind)
            }

            date <= today.plusDays(WEEKDAY_TAG_DAYS) -> {
                val short = date.format(shortWeekday).replaceFirstChar { it.titlecase(HomeSummary.locale) }
                RecipeBookTag(short, "prévue ${date.format(weekday)}", kind)
            }

            else -> {
                RecipeBookTag(date.format(dayAndShortMonth), "prévue le ${date.format(dayAndMonth)}", kind)
            }
        }
    }

    /** Libellé lu d'une carte : nom, durée et parts, jour prévu, prête, cuisinée, ingrédients de la vignette. */
    fun spoken(
        item: RecipeBookItem,
        tag: RecipeBookTag?,
        photos: List<DishPhoto> = emptyList(),
    ): String =
        listOfNotNull(
            item.entry.recipe.name,
            DishMeta.spoken(item.entry),
            tag?.spoken,
            "prête à cuisiner".takeIf { item.next?.ready == true },
            // Historique, comme le filtre « Déjà cuisinées » : l'un des jours, pas forcément celui qui s'ouvre.
            "déjà cuisinée".takeIf { item.cooked },
            DishPhotos.spoken(photos),
        ).joinToString(", ")

    /** Blancs de [text], insécables compris. */
    private fun blanks(text: String): CharArray = (text.filter { it.isWhitespace() } + ' ').toSet().toCharArray()

    private fun format(pattern: String) = DateTimeFormatter.ofPattern(pattern, HomeSummary.locale)
}
