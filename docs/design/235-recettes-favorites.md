# #235 — Recettes favorites dans les apps

Conception validée dans l'issue #235 (révision du 19/12/2026). Ce document fixe ce que font les deux apps ;
les écarts d'Android sont à la fin. Le contrat serveur est dans `docs/weekly-menus.md`, les photos dans `docs/menu-images.md`.

## Données

- `snapshot` renvoie `favorites` : les copies du compte, tous calendriers confondus, de la plus récente à la plus
  ancienne. Chaque plat du calendrier porte `favorite_id` quand sa recette est en favori.
- Un cache antérieur (sans `favorites`) reste lisible : la liste est vide.
- La copie est ouverte comme un plat (`MenuFavorite.menuEntry`) : son identifiant est celui du favori, sans
  calendrier (UUID nul), révision 0. Ses coches lui sont propres.

## Cœur

- En haut de la recette et de la cuisine : cœur vide « Pas dans les favoris », plein « Dans les favoris ». C'est le
  seul bouton à droite de la barre : avec un second, le nom du plat était rogné (audit iOS). « Recommencer », qui
  était seul dans le menu « … », passe en fin d'étapes, en cours de recette (`recipe.reset`) : section toujours
  présente, bouton désactivé sans coche. Terminée, la carte de fin garde le sien.
- Sur un plat du calendrier : `favorite_add {entry_id, expected_revision}`, ou `favorite_remove {favorite_id}`.
- Sur la copie, le retrait demande confirmation (« Retirer des favoris ? »), puis la feuille se ferme : la copie
  n'existe plus.
- Carte de fin de recette : bouton « C'était bon ? Ajouter aux favoris ». Une fois la recette en favori, la ligne
  « Dans vos favoris » est un simple état : seul le cœur de la barre retire.
- Échec : alerte « Favori non enregistré », puis l'instantané est relu, pour qu'un nouvel essai parte de la révision
  du serveur. Un retrait échoué est titré « Favori non retiré ». Refus `favorite_limit` du serveur : « Vous avez atteint 200 favoris. Retirez-en un pour en ajouter un
  autre. »

## Carnet

- Puces sur trois rangées : « Favoris · n » et « Toutes », « Cette semaine · n » et « Prêtes », « Déjà cuisinées ».
- « Favoris » est choisi d'office, même vide. L'état vide explique le cœur et propose « Voir toutes les recettes ».
- Une carte par favori, même pour deux variantes de même nom : vignette, cœur plein, nom, « 35 min · 4 parts »,
  trois premiers ingrédients. VoiceOver lit « Nom, 35 min · 4 parts, avec … ».
- La recherche parcourt les favoris puis les recettes des menus, en deux groupes titrés (« Favoris »,
  « Recettes des menus »).

## Agents

Sur iOS comme sur Android, la lecture des favoris ne se choisit pas : tout agent connecté lit les favoris du compte, sans
les modifier (décision du 22 décembre 2026, #320). iOS a retiré ses interrupteurs ; Android n'en a jamais eu. La création d'un jeton et l'approbation d'une connexion l'annoncent sous les calendriers :
« Dans tous les cas, l’agent pourra lire toutes vos recettes favorites, sans les modifier. » Les apps déjà installées
peuvent encore envoyer `read_favorites` ou `agent_favorites_set` : le serveur l'accepte, sans effet.

## Rappel après une recette

- Quand la dernière étape est cochée sur cet appareil, une notification locale est prévue une heure plus tard :
  « C'était bon ? » / « Ajoutez « Nom » à vos favoris si elle vous a plu. ». Sans son : il tombe souvent en soirée.
- Un seul par plat (`recipe-favorite.<entryId>`). Aucun si le plat est déjà en favori, pour une copie, ou si le
  réglage est coupé.
- Retiré à l'ajout aux favoris, quand la préparation reprend (une étape décochée), quand le réglage est coupé, à la
  sortie du compte (purge locale), et à chaque instantané où le plat porte `favorite_id` (recette mise en favori
  depuis un autre plat, un autre appareil ou un agent). Une annulation pendant la programmation l'emporte.
- Réglage « Rappel après une recette », Compte → Minuteries (#336), actif par défaut, propre à l'appareil
  (`recipeFavoriteReminder.enabled`).
- L'autorisation du système est demandée à ce moment-là si elle n'a jamais été posée. Après un refus, rien n'est
  redemandé.

## Ouverture depuis une notification

Contrat commun aux rappels de #235, aux minuteurs d'étape (#243) et aux rappels de veille (#230). Les données de la
notification portent, sous `destination` :

| Clé | Type | |
| --- | --- | --- |
| `kind` | `"recipe"` | seule valeur lue pour l'instant |
| `accountId` | UUID | compte qui a programmé la notification |
| `calendarId` | UUID, facultatif | |
| `entryId` | UUID, facultatif | plat du calendrier |
| `favoriteId` | UUID, facultatif | copie ; `entryId` ou `favoriteId` est requis |
| `revision` | entier, facultatif | révision du plat à la programmation |
| `source` | texte | `favorite_reminder`, `step_timer`, `start_reminder` |
| `stepIndex` | entier ≥ 0, facultatif | étape à montrer, base zéro, si la révision n'a pas changé |

À l'appui sur la notification (action par défaut seulement) :

1. La destination est gardée en attente, que l'app soit lancée à froid ou déjà ouverte. Elle n'est lue qu'une fois.
2. Elle attend que rien ne bloque : ni choix du magasin, ni opération de compte, ni alerte sans réponse, ni feuille
   non fermable, ni jeton d'agent affiché, ni saisie non envoyée (invitation à une liste ou à un
   calendrier, connexion, article dicté ou modifié, approbation d'un agent). Limite : le
   formulaire de création d'un jeton, pas encore envoyé, n'est pas retenu. Les menus sont relus d'abord.
   Le serveur a 3 s pour répondre ; ensuite, la recette gardée sur l'appareil s'ouvre. Après une attente, les menus
   sont relus.
3. Autre compte, plat retiré ou accès perdu : onglet Menus, alerte « Recette indisponible ». Recette absente de
   l'appareil et serveur sans réponse : alerte « Recette pas encore chargée », jamais « indisponible ».
4. La recette visée est déjà ouverte : son onglet est montré, sans la rouvrir. Une autre feuille est ouverte
   (recette, partage, agents) : elle se ferme d'abord.
5. Plat présent : son calendrier devient le calendrier choisi, puis son jour s'ouvre dans Menus, et sa recette
   par-dessus (comme « Cuisiner » depuis l'accueil). Favori présent : onglet Recettes, copie ouverte.
6. Courses en cours (décision du 21/12/2026) : la recette, ou l'alerte, s'ouvre par-dessus le mode courses, sans
   l'arrêter ni changer d'onglet. La fermer ramène aux courses. Elle se ferme d'elle-même si la visite expire ou si la
   liste est retirée.
7. Étape visée (`stepIndex`, #243) : la recette défile jusqu'à elle, une seule fois, qu'elle vienne de s'ouvrir ou
   qu'elle soit déjà ouverte sur une autre étape. Seulement si `revision` est celle du plat ; sinon la recette
   s'ouvre dans sa version actuelle, sans viser d'étape.
8. Session perdue ou compte quitté (#243) : « Recette indisponible », même si la recette est gardée sur l'appareil. Une
   relecture refusée par le serveur vaut session perdue.
9. Notification sans `destination` (version antérieure de l'app) : l'app s'ouvre, sans recette.

## Rappel de la veille sur iOS (#364)

- `source` `start_reminder`, avec le compte et le plat, sans révision ni étape, comme sur Android (#230).
- Les menus sont relus sans écran (`RecipeStartRefresh`, `RecipeStartMenus`) à l'ouverture de l'app, à la connexion et à
  chaque actualisation en arrière-plan accordée par iOS. C'est celle de la synchro (`app.parcourses.sync`) : iOS n'accepte
  qu'une demande en attente par app et choisit le moment. Pas d'heure fixe, et rien de garanti.
- Rien n'est écrit dans le cache des menus. Des menus gardés sur l'appareil ne remplacent pas les rappels posés par une
  lecture plus récente (`readAt`).
- App ouverte à 18 h : le rappel s'affiche après une relecture de 3 s au plus ; plat retiré ou déplacé, rien. App fermée
  ou en arrière-plan, iOS l'affiche sans lancer de code : il vaut selon la dernière relecture.
- Nom ou durée changés : le texte affiché à 18 h, app ouverte comprise, est celui de la dernière relecture ; Android le
  met à jour au moment du rappel. Un changement de compte retire les rappels : aucun contrôle du compte hors ligne.

## Volet Android

Mêmes textes, mêmes noms et mêmes règles. Ce qui diffère :

- **Agents** : aucun réglage. Un agent connecté lit les favoris du compte, sans autorisation à part (#320).
- **Copie en cuisine** : même feuille que les plats (`CookingRecipe`), la copie étant présentée comme un plat sans
  calendrier ni jour, révision 0. Retirée des favoris, la feuille se ferme sans message.
- **Rappel** : WorkManager (`RecipeFavoriteWorker`), un travail unique par plat. Programmations et retraits passent par
  une file hors du fil principal, dans l'ordre des demandes. Le canal est de basse importance, donc silencieux.
- **Autorisation** : la question de l'app précède celle du système. Elle n'est pas posée si la personne a déjà répondu à
  celle des minuteurs ou de la veille.
- **Rappel de la veille (#230)** : `source` `start_reminder`, avec le compte et le plat, sans révision ni étape. Les menus
  sont relus par WorkManager (`RecipeStartRefresh`) à l'ouverture de l'app, toutes les 3 h et à 17 h 30, puis à l'heure
  du rappel. Rien n'est écrit dans le cache des menus : hors ligne, un plat jamais affiché dans l'app donne « Recette pas
  encore chargée ».
- **Notification touchée** : comme pour les minuteurs (#243), la recette se pose par-dessus un écran à ne pas quitter.
- **Carnet** : trois rangées de puces qui passent à la ligne en grand texte ; plus de deux colonnes sur un écran large.
