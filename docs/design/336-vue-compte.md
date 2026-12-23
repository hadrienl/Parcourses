# Vue Compte réorganisée (#336)

Conception à valider avant tout code. Maquette : [`336-vue-compte.html`](336-vue-compte.html). La mise en œuvre inclut #333 et #334 et passe après #308.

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

Quatre blocs, dans le même ordre partout, un seul niveau de sous-pages :

1. **Le compte**, sans titre : Adresse e-mail, Prénom, Se déconnecter. Sans compte : Se connecter.
2. **Réglages** : Agents autorisés ›, Minuteurs de recette ›, Rappel après une recette (interrupteur).
3. **Vos données** : Supprimer mes données…
4. **À propos** ›

Au-dessus, seulement s'il y a un problème : un bandeau avec l'explication et l'action.

Raisons :

- Une ligne, une chose. Les explications gardent leur texte, mais passent sous le bloc.
- La suppression reste au premier niveau, sous son titre actuel, seule ligne rouge de l'écran.
- « Supprimer mes données… » et « À propos » gardent leurs noms, cités par le site. « Vos données » reste le titre connu de la section.
- Pas de page « Réglages » : trois lignes ne justifient pas un niveau de plus.

## Déplacements à valider

Aucune fonction n'est retirée.

1. **Suppression sans compte e-mail** : d'À propos vers Compte, « Vos données ». Un seul endroit pour tous. À propos dit alors « depuis l'écran Compte » au lieu de « ci-dessous ».
2. **Réinitialiser la session** (Android) : d'À propos vers un bandeau en tête de Compte, titré « Session illisible ». Les étapes restent celles d'aujourd'hui : confirmation, échec, puis « Session réinitialisée », suivi du bandeau de reconnexion pour un compte e-mail. Le point de la pastille reste ; celui de la ligne À propos disparaît.
3. **Compte suspendu** : état nouveau, voir plus bas.

Sans effet sur les fonctions :

- « Se déconnecter » prend la couleur d'action sur les deux plateformes. Sa confirmation reste rouge.
- Rappel et Minuteurs deviennent visibles sans compte e-mail sur iOS, comme sur Android.
- L'icône des minuteurs est un minuteur partout ; la cloche va au rappel.
- « Révoquer » est rouge sur Android aussi, et le dialogue du prénom y dit « Enregistrer » au lieu de « Terminer ».
- « Vaut aussi pour les minuteurs en cours. Sur cet appareil. » est ajouté sur Android.

## Agents autorisés

- Page poussée depuis Compte, avec le contenu et l'ordre actuels. « Fermer » devient le retour natif. Sur Android, les étapes de chaque agent, la saisie du code et la création d'un jeton deviennent aussi des pages.
- Le menu « ⋯ » de Menus perd l'entrée. « Connecter mon agent », affiché quand Menus est vide, reste et ouvre cette même page dans Compte.
- « Révoquer » retire la ligne et laisse sur la page, au lieu de tout fermer.
- Un lien ou un QR code ouvre toujours directement la demande, par-dessus l'écran affiché. « Changer de compte » mène à Compte et garde la demande.
- Si la fonction menus est un jour masquée (#179), la ligne l'est aussi.

## États

| État | Ce qui s'affiche |
| --- | --- |
| Connecté | Les quatre blocs |
| Non connecté | « Se connecter » à la place du bloc compte. Agents autorisés invite à se connecter, au-dessus de « Connecter un agent » et « Approuver une connexion » ; « Agents connectés », illisible sans compte, est absent |
| Sans serveur | Ni « Se connecter » ni « Agents autorisés » ; textes de suppression « de cet appareil » |
| Reconnexion nécessaire | Bandeau. Prénom non modifiable mais lisible, « Se déconnecter » absent, comme aujourd'hui. Même bandeau dans Agents autorisés |
| Changement de compte bloqué | Bandeau, en premier. Sans messagerie, l'adresse s'affiche dedans |
| Compte suspendu | Bandeau « Compte suspendu », « Nous écrire », « Continuer sans compte ». Prénom non modifiable, « Se déconnecter » absent |
| Suppression ou déconnexion en cours | Voile bloquant, non annulable |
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

La suppression ne peut pas passer par le serveur avec un compte suspendu. Elle doit suivre la voie existante « supprimées de cet appareil », avec « Écrire un e-mail » pour le serveur.

À vérifier à la mise en œuvre :

- cette voie de suppression, et « Continuer sans compte » : aujourd'hui, il exige que la session locale ait disparu (`needsSignIn`), ce qu'un refus du serveur ne garantit pas ;
- sur Android, clé illisible : ce que valent alors l'adresse, le prénom et « Se déconnecter ».

## Très grande taille de texte

- Les icônes décoratives disparaissent, le texte prend toute la largeur.
- L'interrupteur, « Révoquer » et « Écouter » (Android) passent sous leur texte.
- L'adresse e-mail se coupe n'importe où ; aucun texte n'est tronqué.
- Un dialogue plus haut que l'écran défile, ses boutons restent accessibles.
- Cibles de 44 pt (iOS) et 48 dp (Android) au moins.
- Le rappel est lu en une fois : libellé, explication, état.

## Textes qui citent un chemin

À changer à la mise en œuvre, jamais avant l'arrivée des apps correspondantes. Tout `site/` demande l'accord explicite de l'éditeur.

| Fichier | Passage |
| --- | --- |
| `site/confidentialite/index.html:95` | « Menus », puis « Agents autorisés » |
| `site/oauth/index.html:55` | Menus, « Agents autorisés », « Approuver une connexion » |
| `site/oauth/index.html:110` | « Agents autorisés » dans les menus de l'app |
| `site/p/index.html:21` | Menus, « Agents autorisés », « Approuver une connexion » |
| `site/supprimer-mes-donnees/index.html:27` | Initiale dans Mes listes : déjà faux sur iOS |
| `site/supprimer-mes-donnees/index.html:28` | Sans compte e-mail : À propos |
| `site/index.html:316` | Suppression dans À propos sans compte e-mail ; à reporter dans #309 |
| `docs/app-store-privacy.md:48-50, 96`, `docs/play-data-safety.md:92, 189` | Chemins de suppression et de révocation |
| `docs/design/158-*.md`, `SYNC.md` | Chemin des agents |
| `docs/design/212-bottom-navigation.md:87-88` | Données anonymes gérées dans À propos |

`site/confidentialite/index.html:59` et `:116` citent « Agents autorisés » sans chemin : rien à changer.
