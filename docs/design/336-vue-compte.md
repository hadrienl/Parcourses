# Vue Compte réorganisée (#336)

Conception retenue le 23 décembre 2026. Maquette : [`336-vue-compte.html`](336-vue-compte.html). La mise en œuvre inclut #333 et #334. Elle passe après la fusion du lot iOS, de #335 et de #308, qui touchent les mêmes écrans.

Point de départ : `main` (fe43cf61), plus `fix/ios-lot-245-251-248` (2413fe07, iOS) et `feat/308-alarme-minuteurs` (b067dbf6, iOS et Android).

## Inventaire

| Élément | iOS | Android | Vient de |
| --- | --- | --- | --- |
| Accès à la vue | Onglet Compte | Pastille en tête des onglets, page avec retour | décisions des 15 et 17 décembre, inchangées |
| Changement de compte inachevé : « Réessayer », « Nous écrire » | Bandeau en tête | Bandeau en tête | #129 |
| « Reconnectez-vous pour synchroniser. » : « Se reconnecter » | Bandeau | Bandeau | #108 |
| « Se connecter », sans compte e-mail | Seule ligne du premier bloc | Idem | #212 |
| Adresse e-mail (sélectionnable sur iOS), Prénom modifiable, note de confidentialité | Un bloc | Un bloc | #108 |
| « Se déconnecter » | Bloc à part, rouge | Bouton dans le bloc du compte | #108 |
| « Vos données » : « Supprimer mes données… » | Compte avec un e-mail, À propos sinon | Idem | #68, #108 |
| « Réglages » : « Rappel après une recette » | Bloc, pour un compte e-mail seulement | Bloc, pour tous | #235 |
| « Minuteurs de recette » : six sonneries, écoute, autorisations | Bloc à part, pour un compte e-mail seulement | Bloc à part, pour tous ; plus « Alarme en plein écran » | #308, à venir |
| « Agents autorisés » : connecter, approuver, révoquer, créer un jeton | Feuille ouverte depuis Menus | Boîte de dialogue ouverte depuis Menus | #158, à déplacer (#334) |
| Explication sous « Approuver une connexion » | Absente | Absente | #333, à ajouter |
| « À propos » : cartographie, confidentialité, version | Page | Page ; plus « Police » | #212 |
| « Réinitialiser la session » (clé illisible) | Sans objet | Dans À propos, signalé par un point | #51 |

**Ce qui encombre :** six blocs sur iOS, dont trois d'une seule ligne ; des paragraphes entre les actions ; la suppression entre l'identité et les réglages ; les réglages répartis dans trois endroits, Menus compris.

## Organisation retenue

Décidée par l'utilisateur le 23 décembre. Compte contient exactement quatre lignes, dans cet ordre et avec ces noms, sur iOS et Android. Chacune ouvre sa page :

1. **Connexion utilisateur**, avec l'adresse e-mail en valeur secondaire, ou « Non connecté ».
2. **Connexion agents**, l'actuelle « Agents autorisés ».
3. **Minuteries**, l'actuelle « Minuteurs de recette », plus « Rappel après une recette ».
4. **À propos**.

Ni groupe « Réglages », ni autre ligne. Seule exception, dans l'autre sens : une app construite sans serveur n'a pas « Connexion agents », ni de valeur sous « Connexion utilisateur ». Seul un bandeau peut s'ajouter en tête, quand il y a quelque chose à faire. Son bouton agit directement, sans ouvrir de page.

Raisons : une ligne, une chose ; plus de paragraphe ni de rouge au premier niveau ; on voit d'un coup d'œil avec quelle adresse on est connecté.

### Connexion utilisateur

- **Avec un compte :** adresse e-mail (sélectionnable), prénom modifiable, « Se déconnecter », la note de confidentialité actuelle. Puis « Vos données » : « Supprimer mes données… » en rouge, avec sa phrase actuelle.
- **Sans compte :** le formulaire de connexion actuel, puis le même bloc « Vos données ». Une touche depuis Compte, sans bouton « Se connecter » intermédiaire. Le clavier ne s'ouvre qu'en touchant un champ, pour ne pas cacher la suppression.
- **Suppression :** Compte, Connexion utilisateur, « Supprimer mes données… », confirmation. Même chemin avec ou sans compte e-mail : la suppression quitte donc À propos (décidé).
- **Étapes suivantes de la connexion :** le code, puis le rapprochement des listes, prennent toute la page, sans « Vos données ». Retour et changement d'onglet sont bloqués pendant la vérification et le rapprochement. À l'étape du code, ou dès qu'une adresse est saisie, une notification n'interrompt pas la page, comme aujourd'hui avec la feuille (`holdsSheet`).
- **Fin :** l'écran actuel reste. « Voir mes listes » ouvre l'onglet Listes ; « Continuer » (iOS) et « Terminer » (Android) reviennent à Compte.
- Depuis un partage, une invitation ou un bandeau, la connexion garde sa présentation actuelle, clavier ouvert.
- « Changer de compte », pendant l'approbation d'un agent, ouvre cette page : « Se déconnecter » y est.
- Déconnexion en attente de purge : seul le formulaire est désactivé, pas la ligne ni « Vos données ».

### Connexion agents

- Page poussée depuis Compte, avec le contenu et l'ordre actuels, plus l'explication de #333 sous « Approuver une connexion ». « Fermer » devient le retour natif. Sur Android, les étapes de chaque agent, la saisie du code et la création d'un jeton deviennent aussi des pages.
- Le menu « ⋯ » de Menus perd l'entrée. « Connecter mon agent », affiché quand Menus est vide, reste et ouvre cette page.
- « Révoquer » retire la ligne et laisse sur la page, au lieu de tout fermer.
- Un lien ou un QR code ouvre toujours directement la demande, par-dessus l'écran affiché. « Changer de compte » garde la demande.
- Si la fonction menus est un jour masquée (#179), la ligne l'est aussi.

### Minuteries

- La sonnerie, puis « Alarme en plein écran » (Android), puis « Rappel après une recette » dans un groupe à part, avec son explication. Nom, texte et fonctionnement du rappel ne changent pas.
- La page s'ouvre aussi par « Changer la sonnerie », sous un minuteur en cours : même titre et même contenu.
- Limite connue : si les notifications sont refusées, l'interrupteur du rappel reste allumé sans le dire, comme aujourd'hui. À traiter à part.

### Textes nouveaux ou modifiés

Renommages, listés en détail plus bas : « Agents autorisés » devient « Connexion agents », « Minuteurs de recette » devient « Minuteries ».

| Texte | Où | Origine |
| --- | --- | --- |
| « Connexion utilisateur », « Non connecté » | Ligne et titre de page | Nouveaux ; le titre remplace « Se connecter » quand on vient de Compte |
| « dans Compte, Connexion utilisateur » | À propos | Remplace « depuis l'écran Compte » et « ci-dessous » |
| « Connectez-vous avec votre compte e-mail pour autoriser un agent. » | Connexion agents | Nouveau, d'après l'écran d'approbation |
| « Impossible de lire les agents connectés. Vérifiez la connexion. » | Connexion agents | Nouveau |
| « Vous connectez un agent sur un autre appareil ? … » | Connexion agents | #333 |
| « Vaut aussi pour les minuteurs en cours. Sur cet appareil. » | Minuteries, Android | Texte d'iOS |
| « Compte suspendu », « Ce compte est suspendu : … » | Bandeau | Titre nouveau, phrase de la page OAuth |
| « Session illisible », « Session réinitialisée » | Bandeau Android | Titres nouveaux, textes actuels |

Autres changements, sans effet sur les fonctions :

- « Se déconnecter » prend la couleur d'action sur les deux plateformes. Sa confirmation reste rouge.
- Rappel et sonneries deviennent accessibles sans compte e-mail sur iOS, comme sur Android.
- « Voir mes listes », à la fin d'une connexion ouverte depuis Compte, ouvre l'onglet Listes au lieu de seulement fermer l'écran. Depuis un partage ou une invitation, il ferme et la suite reprend, comme aujourd'hui.
- L'icône des minuteries est un minuteur partout.
- « Révoquer » est rouge sur Android aussi, et le dialogue du prénom y dit « Enregistrer » au lieu de « Terminer ».

## Deux bandeaux décidés

Retenus avec la maquette. Aucune fonction n'est retirée.

1. **Réinitialiser la session** (Android) : d'À propos vers un bandeau en tête de Compte, titré « Session illisible ». Les étapes restent celles d'aujourd'hui : confirmation, échec, puis « Session réinitialisée », suivi du bandeau de reconnexion pour un compte e-mail. Le point de la pastille reste ; celui de la ligne À propos disparaît.
2. **Compte suspendu** : bandeau nouveau, voir plus bas.

## États

| État | Ce qui s'affiche |
| --- | --- |
| Connecté | Les quatre lignes, adresse sous « Connexion utilisateur » |
| Non connecté | « Non connecté » sous « Connexion utilisateur », qui ouvre le formulaire. Connexion agents invite à se connecter, au-dessus de « Connecter un agent » et « Approuver une connexion » ; « Agents connectés », illisible sans compte, est absent |
| Sans serveur | Connexion utilisateur ne montre que « Vos données », avec les textes actuels « de cet appareil ». « Connexion agents » est absente : rien n'y fonctionnerait |
| Reconnexion nécessaire | Bandeau en tête de Compte, repris dans Connexion utilisateur et Connexion agents. Prénom lisible mais non modifiable, « Se déconnecter » absent, comme aujourd'hui. La suppression reste |
| Changement de compte bloqué | Bandeau en tête de Compte, en premier. Sans messagerie, l'adresse s'affiche dedans |
| Compte suspendu | Bandeau « Compte suspendu », « Nous écrire », « Continuer sans compte », repris dans Connexion utilisateur et Connexion agents, à la place de « Se reconnecter ». Prénom non modifiable, « Se déconnecter » absent, la suppression reste |
| Suppression ou déconnexion en cours | Voile bloquant, non annulable, sur Connexion utilisateur. Ni retour ni changement d'onglet, de la confirmation au message de fin, puis Compte (iOS : l'app repart sur Aujourd'hui, comme avant) |
| Suppression non confirmée | « Réessayer » ou « Annuler », rien d'autre |
| Suppression hors connexion ou refusée | « Rien n'a été effacé. », textes actuels |
| Suppression limitée à l'appareil | Message actuel, avec « Écrire un e-mail » pour un compte e-mail |
| Déconnexion inachevée | « Réessayer », puis « Nous écrire » à partir du 3ᵉ échec. Android, sans réseau : « Il faut du réseau pour se déconnecter. » |
| Session illisible (Android) | Bandeau « Réinitialiser la session » |
| Agents : aucun, ou lecture impossible | « Aucun agent connecté pour l'instant. », ou message et « Réessayer » |
| Minuteur qui sonne | Bandeau « Arrêter » de #308 au-dessus de tout, sous-pages comprises |

Plusieurs bandeaux à la fois : ils s'empilent, comme aujourd'hui, dans l'ordre changement de compte bloqué, session illisible, compte suspendu, reconnexion.

### Compte suspendu

Les apps ne distinguent pas ce cas : le refus du serveur (`user_banned`) est classé comme une session refusée, d'où, d'après le code, une demande de reconnexion qui ne peut pas aboutir. Proposition : reconnaître ce code et reprendre la phrase déjà validée de la page OAuth (« Ce compte est suspendu : il ne peut pas se connecter pour le moment. »). « Continuer sans compte » existe déjà dans le bandeau des autres onglets, avec sa confirmation.

**Suppression.** Le serveur refuse la session d'un compte suspendu : seules les données de l'appareil peuvent être effacées. L'app le dit avant (« Effacer les données de cet appareil… », page et confirmation) et après (« Les données de cet appareil ont été effacées. »), avec la même phrase : « Votre compte et ses données restent sur nos serveurs tant que votre demande écrite n'est pas traitée. » Jamais « compte supprimé ». Même chose pour un compte e-mail sans session, que l'app ne peut pas distinguer d'un compte suspendu après une relance. Un simple refus du serveur, session encore enregistrée, garde la suppression ordinaire. La portée est écrite dans le drapeau de suppression (`deviceOnly`) : une reprise n'appelle pas non plus le serveur. Une suspension découverte après la confirmation ordinaire n'efface rien. Une erreur réseau ou serveur garde le chemin d'avant (« La suppression n'a pas pu être confirmée. »).

**Compte concerné.** Seuls le rafraîchissement et la lecture de la session ouverte la marquent suspendue. Un code refusé parle de l'adresse saisie, peut-être celle d'un autre compte : le formulaire dit « Le compte de cette adresse est suspendu : il ne peut pas se connecter pour le moment. », et le compte ouvert ne change pas.

**Limites acceptées.** L'état n'est pas gardé après une relance : « Se reconnecter » réapparaît, et le code est alors refusé avec le message ci-dessus. Un compte anonyme suspendu n'a pas de bandeau. Suspension levée pendant que l'app tourne : le bandeau reste jusqu'à la relance.

À vérifier à la mise en œuvre :

- cette voie de suppression, et « Continuer sans compte » : aujourd'hui, il exige que la session locale ait disparu (`needsSignIn`), ce qu'un refus du serveur ne garantit pas ;
- sur Android, clé illisible : ce que valent alors l'adresse, le prénom et « Se déconnecter ».

## Très grande taille de texte

- Les icônes décoratives disparaissent, le texte prend toute la largeur.
- Dans Connexion utilisateur, « Supprimer mes données… » vient après le compte ou le formulaire, en faisant défiler.
- L'interrupteur, « Révoquer » et « Écouter » (Android) passent sous leur texte.
- L'adresse e-mail se coupe n'importe où ; aucun texte n'est tronqué.
- Un dialogue plus haut que l'écran défile, ses boutons restent accessibles.
- Cibles de 44 pt (iOS) et 48 dp (Android) au moins.
- Le rappel est lu en une fois : libellé, explication, état.

## Textes à renommer

« Agents autorisés » devient « Connexion agents » ; « Minuteurs de recette » devient « Minuteries » ; « Menus, Agents autorisés » devient « Compte, Connexion agents » ; la suppression est dans « Compte, Connexion utilisateur ». Lignes relevées sur `main` pour le site, sur `fix/ios-lot-245-251-248` pour les agents sur iOS, sur `feat/308-alarme-minuteurs` pour le reste.

### Apps, à la mise en œuvre

| Fichier | Texte |
| --- | --- |
| iOS `MenusView.swift:89` | Entrée « Agents autorisés » du menu « ⋯ », à retirer |
| iOS `AgentsSheet.swift:73` | Titre « Agents autorisés » |
| iOS `RecipeAlarmSettingsView.swift:71, 144` | Titre et ligne « Minuteurs de recette » |
| Android `MenusView.kt:255` | Entrée « Agents autorisés » du menu « ⋯ », à retirer |
| Android `AgentsDialog.kt:75` | Titre « Agents autorisés » |
| Android `strings.xml:220` | « Minuteurs de recette » |
| Tests | `MenusUITests.swift`, `ParcoursesAccessibilityUITests.swift:1407`, `MenusJourneyTest.kt:129-133` |

Deux phrases de `AgentsSheet.swift` (418-422 sur la branche #308) citent aussi « Agents autorisés » ; la branche iOS les retire. À vérifier après la fusion. Les commentaires de code suivent les nouveaux noms.

Restent tels quels : le nom du widget iOS « Minuteurs de recette » (`RecipeTimersWidget.swift:13`), qui montre les minuteurs en cours et non leurs réglages, et les phrases où « minuteur » désigne un décompte (« Minuteur terminé », « Vaut aussi pour les minuteurs en cours »).

### Site, sans y toucher ici

À publier seulement quand les apps correspondantes sont disponibles, avec l'accord explicite de l'éditeur.

| Fichier | Passage |
| --- | --- |
| `site/confidentialite/index.html:59` | Accès gardé jusqu'au retrait dans « Agents autorisés » |
| `site/confidentialite/index.html:95` | « Menus », puis « Agents autorisés » |
| `site/confidentialite/index.html:116` | Retrait du consentement dans « Agents autorisés » |
| `site/oauth/index.html:55` | Menus, « Agents autorisés », « Approuver une connexion » |
| `site/oauth/index.html:110` | « Agents autorisés » dans les menus de l'app |
| `site/p/index.html:21` | Menus, « Agents autorisés », « Approuver une connexion » |
| `site/supprimer-mes-donnees/index.html:27-28` | Suppression par l'initiale dans Mes listes, ou À propos sans compte e-mail : un seul chemin désormais |
| `site/index.html:316` | Suppression dans l'écran Compte, ou À propos sans compte e-mail ; à reporter dans #309 |

« Minuteurs de recette » n'apparaît pas sur le site.

### Documents

| Fichier | Passage |
| --- | --- |
| `docs/play-declarations-308.md:16` | « Compte > Minuteurs de recette », texte destiné à la Play Console : à garder identique à l'app envoyée |
| `docs/app-store-privacy.md:48-50, 96`, `docs/play-data-safety.md:92, 189` | Chemins de suppression et de révocation |
| `docs/weekly-menus.md:27`, `shared/test-vectors/agent-connection/README.md:3` | « Agents autorisés » |
| `docs/design/235-recettes-favorites.md:48, 60`, `SYNC.md:241` | « Agents autorisés », et le rappel dans Compte, Réglages |
| `docs/design/308-alarme-minuteurs.md:119, 145`, `docs/design/308-essai-telephone.md:56`, `design/308-alarme-minuteurs.html:123, 263` | « Minuteurs de recette » |
| `docs/design/212-bottom-navigation.md:87-88` | Données anonymes gérées dans À propos |

Les conceptions de #158 et les entrées datées de `SYNC.md` racontent le passé : elles ne changent pas.

## Découpage de l'implémentation

Deux PR indépendantes, une par plateforme, depuis `main` à jour. Mêmes textes et mêmes noms des deux côtés ; `SYNC.md` note l'écart tant qu'une seule est fusionnée. Aucun changement de serveur. Fichiers relevés sur `feat/308-alarme-minuteurs`, à revoir après les fusions.

Ordre dans chaque PR, un commit par étape :

1. Les quatre lignes, et Connexion utilisateur avec « Vos données ».
2. Connexion agents en page, entrée retirée de Menus, explication de #333.
3. Minuteries, avec le rappel.
4. Les bandeaux, puis les textes et les documents.

### PR Android

| Partie | Fichiers |
| --- | --- |
| Compte et connexion | `AccountScreen.kt`, `AccountLinks.kt`, `AccountLinkScreen.kt`, `SignInContext.kt`, `RootRoutes.kt`, `Navigation.kt` |
| À propos, suppression, session | `AboutScreen.kt`, `AboutRoute.kt` |
| Agents | `AgentsDialog.kt` (devient des pages), `MenusDialogs.kt`, `MenusScreen.kt` ; module `feature/lists` : `MenusView.kt`, `MenusEmptyState.kt` |
| Minuteries | `RecipeAlarmSettingsScreen.kt`, `RecipeFavoriteUi.kt` |
| Compte suspendu | `core/data` : `account/AccountSession.kt` (reconnaître `user_banned`) |
| Textes | `strings.xml` |

Tests à adapter : `AccountScreenTest`, `AccountLinkScreenTest`, `AccountLinkKeyboardTest`, `SignInContextTest`, `AboutScreenTest`, `SessionResetTest`, `PurgeFailureUiTest`, `RecipeAlarmSettingsUiTest`, `MenusDialogsTest`, `MenusJourneyTest`, `MenusViewTest`, `AccountFollowupsTest`. Captures de référence à refaire : `account-*`, `about-*`, `sign-in-*`, `recipe-alarm-settings-*`, plus une pour Connexion agents.

### PR iOS

| Partie | Fichiers |
| --- | --- |
| Compte et connexion | `AccountTab.swift`, `AccountView.swift`, `AccountViews.swift`, `AccountSignInView.swift`, `AppNavigation.swift`, `RootView.swift` |
| À propos, suppression | `AboutView.swift`, `AboutTexts.swift`, `AccountDeletionViews.swift` |
| Agents | `AgentsSheet.swift` (devient une page), `MenusView.swift`, `Pairing.swift` |
| Minuteries | `RecipeAlarmSettingsView.swift`, `RecipeFavoriteReminders.swift` |
| Compte suspendu | `AccountSession.swift`, `AccountEntry.swift` (reconnaître `user_banned`) |

Tests à adapter : `AccountTabTests`, `AccountEntryTests`, `AccountLinkTests`, `AppNavigationTests`, `PurgeFailureTests` ; tests d'interface `AccountScreenUITests`, `AccountDeletionUITests`, `AboutUITests`, `RootTabsUITests`, `MenusUITests`, `RecipeAlarmUITests`, `PurgeFailureUITests`, `ParcoursesAccessibilityUITests`.

### À couvrir par des tests, sur les deux plateformes

- Quatre lignes exactement, dans l'ordre, avec et sans compte ; bandeau en plus seulement en cas de problème.
- Suppression atteinte depuis Connexion utilisateur : avec un compte, sans compte, sans serveur, en reconnexion et pendant une purge en attente.
- Formulaire sans clavier depuis Compte, avec clavier depuis un partage ou une invitation.
- Retour et onglets bloqués pendant la vérification, le rapprochement et la suppression.
- « Changer de compte » ouvre Connexion utilisateur et garde la demande de l'agent.
- « Connecter mon agent » (Menus vide) ouvre Connexion agents ; « Changer la sonnerie » ouvre Minuteries.
- Refus `user_banned` : bandeau « Compte suspendu », jamais « Se reconnecter ». Une session refusée pour une autre raison garde le bandeau actuel.
- Android : session illisible, réinitialisation réussie et échouée.
- Très grande taille de texte, clair et sombre, VoiceOver et TalkBack.

Avant de coder le bandeau « Compte suspendu », lever les deux points « À vérifier » plus haut.

Le site et le texte de la Play Console suivent la sortie des apps, avec l'accord de l'éditeur, hors de ces deux PR.
