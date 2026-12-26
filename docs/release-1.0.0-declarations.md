# 1.0.0 : déclarations à remplir dans les consoles

Ticket #371. À remplir par l'utilisateur. **Rien n'est saisi ni envoyé.** Les noms des rubriques peuvent varier un peu
dans les consoles. « Nouveau » : apparu avec la 1.0.0. Le reste a dû être déclaré pour la 0.1 : le comparer, sans tout
ressaisir. Nous n'avons pas accès aux réponses actuelles des consoles.

Aucun code ni mot de passe ici : l'adresse et le code du compte de revue sont dans le gestionnaire de mots de passe.

## Google Play Console

### 1. Statut de professionnel (possible dès maintenant)

- [ ] *Statut de commerçant (DSA)* : à déclarer par l'utilisateur, personne ne peut répondre à sa place. Si la réponse est
      « commerçant », Google affiche des coordonnées publiques et peut demander des justificatifs.

### 2. Sécurité des données (possible dès maintenant)

*Contenu de l'application › Sécurité des données.*

| Question | Réponse |
| --- | --- |
| L'app collecte ou partage des données | Oui |
| Données chiffrées en transit | Oui |
| Moyen de demander la suppression | Oui : `https://parcourses.hadrien.eu/supprimer-mes-donnees/` |

Pour chaque type : **partagé, non**.

- [ ] Avant de remplir : la boîte Gmail qui reçoit les signalements est-elle un compte Google Workspace ? Si oui, rien ne change.
      Si c'est un compte personnel, trancher « partagé » pour le nom, l'ID utilisateur et les autres contenus générés par
      l'utilisateur (`docs/play-data-safety.md`, §3).

| Type | Éphémère | Obligatoire | Finalités |
| --- | --- | --- | --- |
| **Nouveau** : Photos et vidéos › Photos | Non | Non, facultatif | Fonctionnement de l'application |
| **Nouveau** : Position › Position exacte | **Non** | Non, facultatif | Fonctionnement de l'application |
| Position › Position approximative | Oui | Non, facultatif | Fonctionnement de l'application |
| Informations personnelles › Nom | Non | Non, facultatif | Fonctionnement de l'application, Gestion du compte, Prévention des fraudes, sécurité et conformité |
| Informations personnelles › Adresse e-mail | Non | Non, facultatif | Fonctionnement de l'application, Gestion du compte |
| Informations personnelles › ID utilisateur | Non | Oui | Fonctionnement de l'application, Gestion du compte, Prévention des fraudes, sécurité et conformité |
| Informations financières › Historique des achats | Non | Oui | Fonctionnement de l'application |
| Activité dans les applications › Interactions avec l'application | Non | Oui | Fonctionnement de l'application |
| Activité dans les applications › Historique des recherches dans l'application | Oui | Non, facultatif | Fonctionnement de l'application |
| Activité dans les applications › Autres contenus générés par l'utilisateur | Non | Oui | Fonctionnement de l'application, Prévention des fraudes, sécurité et conformité |

- Ne rien cocher pour l'audio, les contacts, les journaux de plantage, ni les identifiants d'appareil.
- Les photos sont un fait : le serveur les garde, avec le compte qui les a ajoutées.
- « Prévention des fraudes, sécurité et conformité » couvre les blocages et les signalements. Un signalement copie, selon le
  cas, un prénom, le nom d'une liste ou d'un calendrier, des noms d'articles ou de recettes, ou un mot du catalogue.
- Champ « Création de compte », s'il est demandé : adresse e-mail et code à usage unique. Même lien de suppression.
- Position exacte, **non éphémère** : les coordonnées GPS ne sont pas gardées, mais chaque visite garde le compte, le magasin et
  l'heure. Google affichera donc « Position » sur la fiche. Position approximative : seulement les coordonnées, non gardées.
- Une réponse est un choix proposé, que l'utilisateur peut changer : l'historique des achats.
  Raisons dans `docs/play-data-safety.md`, §5.
- Si une explication est demandée :

  > Les menus sont facultatifs et demandent un compte avec adresse e-mail. Les recettes et leurs photos sont ajoutées par un assistant IA que la personne, ou un autre membre du calendrier, choisit et connecte. Chacun peut retirer le sien à tout moment dans Compte, « Connexion agents ». L'app n'accède ni à l'appareil photo, ni aux photos du téléphone. Notre serveur retire les métadonnées des photos et les garde dans un espace privé, sans adresse publique.

### 3. Contenus et accès (possible dès maintenant)

- [ ] *Classification du contenu* : vérifier que la réponse sur les échanges ou le partage de contenu entre utilisateurs est
      **oui** (listes, calendriers, prénoms). Pas d'achat, pas de jeu d'argent, position non montrée aux autres.
      Si le questionnaire demande des références à l'alcool : **oui**, noms et photos de produits, sans vente ni incitation.
- [ ] *Annonces* : l'app ne contient **aucune** annonce. *Identifiant publicitaire* : **non**.
- [ ] *Applications de santé* : **aucune** fonction de santé.
- [ ] *Public cible* : tranche d'âge choisie par l'utilisateur. Proposition : 18 ans et plus, ou 13 ans et plus, sans les enfants,
      pour ne pas relever des règles « Familles ».
- [ ] *Accès à l'application* : une partie exige un compte. Adresse et code du compte de revue, avec cette consigne :

  > Ouvrez l'onglet Listes, touchez l'icône de compte en haut de l'écran, puis « Connexion utilisateur ». Saisissez l'adresse, puis le code fourni : aucun e-mail n'est envoyé. L'onglet Menus contient déjà des plats. Sans compte, on peut créer des listes et faire ses courses ; les menus, les recettes favorites, le partage et la connexion d'agents demandent ce compte.

### 4. Autorisations (après l'envoi du build de test)

Ces écrans n'apparaissent en principe qu'une fois l'AAB reçu par Google.

- [ ] **Nouveau** : *Intents plein écran*. App éligible à l'accord automatique : **non**. Usage :

  > Parcourses affiche les recettes et lance un minuteur par étape de cuisson. L'utilisateur peut choisir, dans Compte > Minuteries, que la fin d'un minuteur occupe l'écran verrouillé, avec "Arrêter" et "Ouvrir la recette". L'option est désactivée par défaut. Sans cette autorisation, l'alarme reste une notification.

- [ ] **Nouveau** : *Services de premier plan*, type `systemExempted`, seulement si Google le demande. Description, effet d'une
      interruption, puis lien vers une vidéo (minuteur « Repos 1 min » d'une recette d'essai, absente du compte de revue, téléphone verrouillé, sonnerie, « Arrêter ») :

  > À la fin d'un minuteur lancé par l'utilisateur, le service joue la sonnerie d'alarme jusqu'à ce qu'il l'arrête, cinq minutes au plus par minuteur.

  > L'utilisateur n'entend pas la fin de la cuisson. Le plat peut brûler.

- Rien à déclarer, d'après les pages lues, pour les alarmes exactes, le micro et les notifications.
- Si l'envoi est refusé à cause de `systemExempted`, nous prévenir avant de changer quoi que ce soit.

### 5. Juste avant la mise en production

- [ ] *Vue d'ensemble de la publication* : **publication gérée activée**. Sans elle, la fiche et l'app sortent dès l'accord de
      Google.

## App Store Connect

### 1. Statut de commerçant (possible dès maintenant)

- [ ] *Entreprise* ou *Conformité*, règlement sur les services numériques (DSA) : même réponse que chez Google.

### 2. Confidentialité de l'app (possible dès maintenant)

- [ ] **Nouveau** : *Contenu utilisateur › Photos ou vidéos*. Finalité « Fonctionnement de l'app », liées à l'utilisateur
      **oui**, suivi **non**.
- [ ] **Nouveau** : *Localisation › Localisation précise*. Finalité « Fonctionnement de l'app », liée à l'utilisateur **oui**, suivi
      **non**. Motif : le magasin et l'heure de chaque visite sont gardés avec le compte.
- [ ] Vérifier que ces six types sont là, avec les mêmes réponses : adresse e-mail, nom, autre contenu utilisateur,
      identifiant utilisateur, historique d'achats, interaction avec le produit.
- [ ] Ne pas déclarer la localisation approximative, l'audio, les contacts, l'historique de recherche ni les diagnostics.
- [ ] URL de la politique : `https://parcourses.hadrien.eu/confidentialite/`.

### 3. Âge et chiffrement

- Rien à saisir : la classification (4+, « contenu généré par les utilisateurs » : oui) part avec `fastlane metadata`, et la
  réponse sur le chiffrement est dans l'app.
- [ ] **Choix à valider** : la classification répond « aucune » référence à l'alcool. Apple vise sa consommation ; l'app montre
      seulement un rayon et des photos de produits, dont des verres servis. Lecture plus prudente : « peu fréquent », soit 13+.
- [ ] Après l'envoi, vérifier que l'âge affiché est « 4+ » (il peut différer selon le pays).

### 4. Informations pour la revue (quand la version 1.0.0 existe)

- [ ] *Connexion requise* : **oui**, adresse et code du compte de revue dans leurs champs, jamais dans les notes.
- [ ] *Coordonnées* : nom, téléphone et adresse de la personne à joindre.
- [ ] *Notes* :

  > La version 1.0.0 ajoute les menus de la semaine, les recettes à suivre étape par étape, les minuteurs et la dictée des articles.
  >
  > Connexion : onglet Compte, « Connexion utilisateur », adresse puis code de démonstration ; aucun e-mail n'est envoyé. L'onglet Menus contient déjà des plats. Touchez un plat : sa recette s'ouvre. Cochez une étape qui indique une durée, par exemple « Enfourner 45 minutes », pour lancer un minuteur. Fermez la recette, puis touchez « Faire les courses » en bas de l'onglet Menus pour créer une liste.
  >
  > Contenu des utilisateurs (règle 1.2) : une invitation, un membre ou un calendrier partagé par une autre personne se signalent depuis leur menu « … », où l'on peut aussi bloquer la personne. Une liste partagée par une autre personne se signale par « Signaler la liste », en bas de sa feuille de partage. Pour essayer : l'invitation « Pique-nique » ou la liste « Apéro de samedi », toutes deux de Camille. Un mot proposé par le catalogue commun, anonyme, peut être signalé par un appui long. Les signalements sont examinés sous 24 heures. L'adresse de contact et les règles d'utilisation sont dans Compte, « À propos ».
  >
  > L'app n'embarque aucune intelligence artificielle et n'envoie rien à un service d'IA. L'utilisateur peut connecter lui-même son propre assistant (Claude ou ChatGPT, par exemple) depuis Compte, « Connexion agents ». Il choisit les calendriers accessibles, donne son accord avant tout accès, et peut le révoquer au même endroit. Un assistant connecté peut aussi lire les recettes favorites, sans les modifier ; l'app l'indique avant l'accord. Cette connexion est facultative et n'est pas nécessaire pour tester l'app.
  >
  > Le micro sert seulement à dicter des articles, à partir d'iOS 26. La reconnaissance se fait sur l'appareil, et l'audio n'est ni enregistré ni envoyé.
  >
  > Suppression du compte : Compte, « Connexion utilisateur », « Supprimer mes données… ».

- [ ] *Publication* : **publier manuellement cette version**.

## Ce que nous faisons avant

- Fait : `NSPrivacyCollectedDataTypePhotosorVideos` et `NSPrivacyCollectedDataTypePreciseLocation` : le changement est dans le manifeste iOS et dans son test, sur `release/0.2.0`. À vérifier dans le commit
  archivé, test rejoué.
- Mettre en ligne la politique de confidentialité à jour (`fix/371-confidentialite`) **avant** la soumission : les réponses
  ci-dessus doivent correspondre à ce qu'elle dit.
- Remettre à zéro le compte de revue juste avant chaque soumission, puis tous les quatre jours pendant la revue, avec l'accord de
  l'utilisateur : ses plats ne couvrent que six jours. Commande : `select accounts.reset_review_account(false);`. Sans `false`,
  le relecteur serait déconnecté.
- Mettre la date du jour de publication en tête de la politique de confidentialité.
