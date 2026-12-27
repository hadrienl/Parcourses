package fr.parcourses.app

import androidx.navigation3.runtime.NavKey
import androidx.savedstate.serialization.SavedStateConfiguration
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass
import kotlin.uuid.Uuid

/** Routes de la pile (#10 §8.1). */
@Serializable
sealed interface Route : NavKey {
    /** Racine de l'onglet Aujourd'hui (#212). */
    @Serializable
    data object Today : Route

    /** Racine de l'onglet Listes : « Mes listes » (#212). */
    @Serializable
    data object Lists : Route

    /** « À propos », ouvert depuis la vue Compte (#233) : attribution des données, confidentialité, version. */
    @Serializable
    data object About : Route

    /** Vue Compte, ouverte par la pastille (#233) : quatre lignes, une page chacune (#336). */
    @Serializable
    data object Account : Route

    /**
     * « Connexion utilisateur » : le compte e-mail ou le formulaire de connexion, et « Vos données ». [context] :
     * raison de la connexion en cours, changée sur place si un lien d'invitation arrive pendant la saisie.
     */
    @Serializable
    data class UserConnection(
        val context: SignInContext = SignInContext.SignIn,
    ) : Route

    /** « Connexion agents » (#158, #336). */
    @Serializable
    data object Agents : Route

    /** Marche à suivre pour connecter [client]. */
    @Serializable
    data class AgentSteps(
        val client: AgentClient,
    ) : Route

    /** Vidéo de [client], en plein écran (#385). */
    @Serializable
    data class AgentVideo(
        val client: AgentClient,
    ) : Route

    /** Création d'un jeton pour [client]. Le jeton n'est pas dans la route, qui est écrite sur le disque. */
    @Serializable
    data class AgentToken(
        val client: AgentClient,
    ) : Route

    /** « Saisir un code » : approuver une connexion lancée sur un autre appareil. */
    @Serializable
    data object AgentCode : Route

    /** « Minuteries » : sonnerie, alarme en plein écran, rappel après une recette. */
    @Serializable
    data object RecipeTimers : Route

    /** « Se connecter » (#87) : lier une adresse, ou se reconnecter à un compte e-mail. [context] : pourquoi. */
    @Serializable
    data class SignIn(
        val context: SignInContext = SignInContext.SignIn,
    ) : Route

    /**
     * « Partager la liste » (propriétaire) ou « Membres » (membre) de [listId] (#87, lot 87.6) : dialogue plein écran.
     * [slot] : comme pour [ListDetail].
     */
    @Serializable
    data class ShareList(
        val listId: String,
        val slot: String = Uuid.random().toString(),
    ) : Route

    /**
     * Racine de l'onglet Menus (#226), ouverte sur la semaine du lundi [week] (`yyyy-MM-dd`) ; la semaine choisie
     * ensuite est l'état de l'écran. [slot] : un par ouverture, donc une semaine et des jours passés neufs.
     */
    @Serializable
    data class Menus(
        val week: String,
        val slot: String = Uuid.random().toString(),
    ) : Route

    /** Vue d'un jour des menus (`yyyy-MM-dd`), posée sur sa semaine. [slot] : comme pour [Menus]. */
    @Serializable
    data class MenuDay(
        val day: String,
        val slot: String = Uuid.random().toString(),
    ) : Route

    /** Racine de l'onglet Recettes : le carnet (#226). [slot] : comme pour [Menus]. */
    @Serializable
    data class Recipes(
        val slot: String = Uuid.random().toString(),
    ) : Route

    /** « Invitations (n) » : les invitations reçues, une carte chacune. */
    @Serializable
    data object Invitations : Route

    /**
     * Invitation ouverte par son lien. Le jeton n'est **pas** dans la route (sauvegardée avec la pile, donc écrite sur
     * le disque) : il reste en mémoire dans le conteneur (#87 §1.3). [slot] : un par ouverture du lien, donc un
     * modèle neuf qui lit le jeton du moment ; un second lien remplace le premier.
     */
    @Serializable
    data class Invitation(
        val slot: String = Uuid.random().toString(),
    ) : Route

    /**
     * [slot] identifie l'écran, pas la liste : si la liste change d'identifiant (reprise de compte), la clé change
     * mais pas l'écran, qui garde son état et sa saisie en cours.
     */
    @Serializable
    data class ListDetail(
        val listId: String,
        val slot: String = Uuid.random().toString(),
    ) : Route

    /** Choix du magasin avant de faire les courses de [listId] (#10 §8.1). [slot] : comme pour [ListDetail]. */
    @Serializable
    data class StorePicker(
        val listId: String,
        val slot: String = Uuid.random().toString(),
    ) : Route

    /**
     * Mode courses de [listId] dans le magasin [storeId] (`null` : sans magasin, ni visite ni instantané). La
     * visite n'est pas dans la route : elle est ouverte (ou reprise) par l'écran, une visite par liste et magasin.
     * [slot] : comme pour [ListDetail].
     */
    @Serializable
    data class Shopping(
        val listId: String,
        val storeId: String?,
        val slot: String = Uuid.random().toString(),
    ) : Route

    /**
     * Fin des courses : remplace [Shopping] dans la pile (pas de retour en mode courses, #10 §8.1). Le résumé est
     * dans la route, donc sauvegardé avec la pile : après la mort du processus, il revient tel quel et aucune visite
     * n'est rouverte. [slot] : neuf, jamais celui du mode courses remplacé. La clé de contenu de l'entrée porte son
     * `ViewModelStore` : la reprendre garderait le `ShoppingViewModel` en vie tant que le résumé est affiché (#54, M5).
     */
    @Serializable
    data class ShoppingSummary(
        val listId: String,
        val summary: fr.parcourses.feature.shopping.ShoppingSummary,
        val slot: String = Uuid.random().toString(),
    ) : Route
}

internal val routeConfiguration =
    SavedStateConfiguration {
        serializersModule =
            SerializersModule {
                polymorphic(NavKey::class) {
                    subclass(Route.Today::class)
                    subclass(Route.Lists::class)
                    subclass(Route.About::class)
                    subclass(Route.Account::class)
                    subclass(Route.UserConnection::class)
                    subclass(Route.Agents::class)
                    subclass(Route.AgentSteps::class)
                    subclass(Route.AgentVideo::class)
                    subclass(Route.AgentToken::class)
                    subclass(Route.AgentCode::class)
                    subclass(Route.RecipeTimers::class)
                    subclass(Route.SignIn::class)
                    subclass(Route.ListDetail::class)
                    subclass(Route.StorePicker::class)
                    subclass(Route.Shopping::class)
                    subclass(Route.ShoppingSummary::class)
                    subclass(Route.ShareList::class)
                    subclass(Route.Menus::class)
                    subclass(Route.MenuDay::class)
                    subclass(Route.Recipes::class)
                    subclass(Route.Invitations::class)
                    subclass(Route.Invitation::class)
                }
            }
    }
