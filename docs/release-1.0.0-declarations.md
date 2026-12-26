# 1.0.0 : réponses à saisir dans les consoles

Ticket #371. État des consoles relevé le 26 décembre 2026 à 18 h. **Rien n'est saisi, publié ni envoyé.** Chaque ligne donne la
question et la réponse. Un libellé peut différer un peu à l'écran : suivre le sens. Une question absente de ce document : s'arrêter
et demander.

Ni code ni mot de passe ici : ceux du compte de revue sont dans le gestionnaire de mots de passe.

## À savoir avant de cliquer

### Ce qui devient public ou part en examen

| Geste | Effet |
| --- | --- |
| App Store Connect, Confidentialité de l'app, **« Publier »** | **Public tout de suite** sur la fiche en ligne, sans examen ([Apple](https://developer.apple.com/help/app-store-connect/manage-app-information/manage-app-privacy)). « Enregistrer » seul ne publie rien |
| App Store Connect, statut de commerçant (DSA) | Affiché sur la fiche dans l'Union européenne |
| Play Console, « Enregistrer » ou « Envoyer » dans *Contenu de l'application* | Rien de public : la modification attend dans *Vue d'ensemble de la publication* ([Google](https://support.google.com/googleplay/android-developer/answer/9859654)) |
| Play Console, **« Envoyer pour examen »** | Part chez Google, avec **toutes** les modifications en attente. Publiée dès l'accord de Google, sauf si la **publication gérée** est activée : l'activer d'abord |
| Play Console, questionnaire de classification | Les réponses partent à l'IARC, qui envoie un certificat par e-mail. Le changement attend ensuite, comme les autres, « Envoyer pour examen » |

Ordre : publier la politique de confidentialité et la page de suppression (`fix/371-confidentialite`), puis « Publier » chez Apple et « Envoyer pour
examen » chez Google. Sinon, les réponses et la politique se contredisent.

### Ce que l'utilisateur seul peut affirmer

| Sujet | État |
| --- | --- |
| Statut de professionnel, Google | Déjà déclaré : « ne s'applique pas ». Ne pas y toucher |
| Statut de commerçant (DSA), Apple | À déclarer par l'utilisateur. Doit concorder avec Google : « Ce n'est pas un compte de commerçant » |
| Coordonnées pour l'équipe de revue d'Apple | Nom, téléphone et adresse e-mail : à donner par l'utilisateur |
| Public cible, Google | Déjà réglé : 18 ans et plus. Ne pas y toucher |
| Santé, Google | **À confirmer par l'utilisateur avant la saisie.** Réponse proposée : « aucune fonctionnalité de santé » (section 3) |
| Accord pour « Publier » (Apple) et « Envoyer pour examen » (Google) | À donner par l'utilisateur. Chez Apple, un accord pour les trois étapes ; chez Google, un accord par envoi |

## Google Play Console

*Surveiller et améliorer › Règles et programmes › Contenu de l'application.*

### 1. Sécurité des données

| Question | Réponse |
| --- | --- |
| L'application collecte ou partage des types de données obligatoires | **Oui** |
| Toutes les données collectées sont chiffrées lors de leur transit | **Oui** |
| Création de compte | **Nom d'utilisateur et autre méthode d'authentification** (adresse e-mail et code à usage unique). Libellé à vérifier à l'écran, absent de l'aide de Google |
| Lien de suppression du compte | `https://parcourses.hadrien.eu/supprimer-mes-donnees/` |
| Moyen de demander la suppression des données | **Oui** |
| Suppression d'une partie des données, sans supprimer le compte | **Oui**, même lien |
| Examen de sécurité indépendant | **Non** |

Types à cocher : ces dix, aucun autre. « Collectées » pour les dix.

| Type | Partagées | Éphémère | Collecte | Finalités de la collecte |
| --- | --- | --- | --- | --- |
| Position › Position approximative | Non | **Oui** | Facultative | Fonctionnement de l'application |
| Position › Position exacte | Non | Non | Facultative | Fonctionnement de l'application |
| Informations personnelles › Nom | **Oui** | Non | Facultative | Fonctionnement de l'application ; Gestion du compte ; Prévention des fraudes, sécurité et conformité |
| Informations personnelles › Adresse e-mail | Non | Non | Facultative | Fonctionnement de l'application ; Gestion du compte |
| Informations personnelles › ID utilisateur | **Oui** | Non | Obligatoire | Fonctionnement de l'application ; Gestion du compte ; Prévention des fraudes, sécurité et conformité |
| Informations financières › Historique des achats | Non | Non | Obligatoire | Fonctionnement de l'application |
| Photos et vidéos › Photos | Non | Non | Facultative | Fonctionnement de l'application |
| Activité dans les applications › Interactions avec l'application | Non | Non | Obligatoire | Fonctionnement de l'application |
| Activité dans les applications › Historique des recherches dans l'application | Non | **Oui** | Facultative | Fonctionnement de l'application |
| Activité dans les applications › Autre contenu généré par l'utilisateur | **Oui** | Non | Obligatoire | Fonctionnement de l'application ; Prévention des fraudes, sécurité et conformité |

Finalité du **partage**, pour les trois types partagés : **Prévention des fraudes, sécurité et conformité**, seule.

**Pourquoi « partagées ».** Le récapitulatif des signalements arrive dans un compte Gmail personnel. Google le traite alors comme
responsable du traitement, et non « selon les instructions » du développeur : l'exception des prestataires ne joue pas
([définition du partage](https://support.google.com/googleplay/android-developer/answer/10787469), [règles de Google](https://policies.google.com/privacy?hl=fr)). L'exception de l'action de
l'utilisateur est douteuse : la personne signalée n'a rien demandé, et l'app ne dit pas que Google reçoit la copie. Dans le doute, la
réponse la plus transparente. **Effet visible** : la fiche Play dira que l'app partage ces données avec des tiers.

L'adresse e-mail n'est pas partagée : le récapitulatif n'en contient pas, et les messages de contact partent de la messagerie de la
personne.

Pas de partage pour le reste : Supabase et Resend sont des prestataires ; les membres d'une liste et les assistants IA reçoivent ce
que la personne a choisi de leur ouvrir. Raisons par type : `docs/play-data-safety.md`.

Si une explication est demandée :

> Les menus sont facultatifs et demandent un compte avec adresse e-mail. Les recettes et leurs photos sont ajoutées par un assistant IA que la personne, ou un autre membre du calendrier, choisit et connecte. Chacun peut retirer le sien à tout moment dans Compte, « Connexion agents ». L'app n'accède ni à l'appareil photo, ni aux photos du téléphone. Notre serveur retire les métadonnées des photos et les garde dans un espace privé, sans adresse publique.

### 2. Autorisations d'accéder à la position (à envoyer avant le 27 janvier 2027)

Déclaration exigée de toute app qui demande `ACCESS_FINE_LOCATION`
([Google](https://support.google.com/googleplay/android-developer/answer/17033915)). Sans elle, les mises à jour sont bloquées. La console affiche le 28 janvier, la page de Google le 27. Google prévoit une prolongation de 60 jours, à demander dans la
Play Console.

| Question | Réponse |
| --- | --- |
| Fonctionnalités visibles qui nécessitent `ACCESS_FINE_LOCATION` | **Rechercher à proximité**, seule |
| Accès en arrière-plan | **Non** : `ACCESS_BACKGROUND_LOCATION` n'est pas dans le manifeste |
| Vidéo | Aucune : Google n'en demande que pour l'arrière-plan. Si le champ est obligatoire, s'arrêter et nous prévenir |

Pourquoi la position approximative ou le bouton de localisation ne suffisent pas (483 caractères) :

> L'app cible l'API 36 ; le bouton de localisation n'est exigé qu'à partir de l'API 37. Parcourses range la liste dans l'ordre des rayons du magasin où se trouve l'utilisateur : il faut donc reconnaître ce magasin précis. Un magasin n'est proposé que s'il est à moins de 150 m et nettement plus proche que les autres. La position approximative (environ 3 km²) ne distingue pas deux magasins voisins. La position est relue à chaque choix du magasin, app ouverte, jamais en arrière-plan.

**Risque.** Google cite la recherche de magasins comme un cas où la position approximative suffit souvent, et réserve l'accès permanent
aux usages continus. Un refus est possible. L'app marche déjà avec la position approximative (liste sans magasin proposé) ou sans
position. Suite conseillée, hors 1.0.0 : passer au bouton de localisation avant de cibler l'API 37.

### 3. Autres écrans

| Écran | Question | Réponse |
| --- | --- | --- |
| Règles de confidentialité | URL | `https://parcourses.hadrien.eu/confidentialite/` |
| Annonces | L'application contient des annonces | **Non** |
| Identifiant publicitaire | L'application utilise un identifiant publicitaire | **Non** |
| Cible et contenu | Tranche d'âge | **18 ans et plus**, seule. « Limiter l'accès des mineurs » : ne pas cocher |
| Applications gouvernementales | Développée par ou pour une administration | **Non** |
| Fonctionnalités financières | | **Mon application ne fournit aucune fonctionnalité financière** |
| Applications de santé | | **Mon application ne fournit aucune fonctionnalité de santé** |
| Applications d'actualités et de magazines | | **Non** |

**Santé.** La rubrique « Nutrition et gestion du poids » cite « planifier les repas », sans condition
([Google](https://support.google.com/googleplay/android-developer/answer/14738291)). Deux réponses possibles :

- « Aucune » (proposée) : nos menus servent à faire les courses, sans calories, régime, conseil ni donnée de santé. Risque : un
  examinateur s'en tient au mot « repas » et demande une correction.
- « Nutrition et gestion du poids » : colle à la lettre du texte. Mais l'app entre dans les règles de santé, avec peut-être un
  avertissement à ajouter à la fiche. Google exige aussi un
  [compte d'organisation](https://support.google.com/googleplay/android-developer/answer/13634885) pour les « applications de santé » ;
  ses exemples sont médicaux, et il ne précise pas si cette rubrique est concernée.

**Accès à l'application** (ou *Informations de connexion*) : **une partie de l'application est restreinte**. Ajouter l'adresse et le
code du compte de revue, puis cette consigne :

> Ouvrez l'onglet Listes, touchez l'icône de compte en haut de l'écran, puis « Connexion utilisateur ». Saisissez l'adresse, puis le code fourni : aucun e-mail n'est envoyé. L'onglet Menus contient déjà des plats. Sans compte, on peut créer des listes et faire ses courses ; les menus, les recettes favorites, le partage et la connexion d'agents demandent ce compte.

### 4. Classification du contenu

Google ne publie pas le questionnaire. Catégorie : **utilitaire ou autre type d'application**, ni jeu, ni réseau social.

| Thème | Réponse |
| --- | --- |
| Violence, peur, sexualité, langage grossier, haine | **Non** |
| Drogues, tabac | **Non** |
| Alcool, mention ou image | **Oui** : noms et photos de produits (vin, bière) |
| Alcool, vente, incitation ou consommation mise en scène | **Non** |
| Jeux d'argent, réels ou simulés | **Non** |
| Les utilisateurs interagissent ou échangent du contenu | **Oui** : listes et calendriers partagés |
| Signalement et blocage | **Oui** |
| Position d'un utilisateur montrée aux autres | **Non** |
| Achats de biens numériques | **Non** |
| Navigateur web ou moteur de recherche | **Non** |

### 5. Après l'arrivée de l'AAB de test

- **Intents plein écran.** L'app a pour fonction principale les alarmes ou les appels : **non**. Usage :

  > Parcourses affiche les recettes et lance un minuteur par étape de cuisson. L'utilisateur peut choisir, dans Compte > Minuteries, que la fin d'un minuteur occupe l'écran verrouillé, avec "Arrêter" et "Ouvrir la recette". L'option est désactivée par défaut. Sans cette autorisation, l'alarme reste une notification.

- **Services de premier plan**, type `systemExempted`, si Google le demande. Description, puis effet d'une interruption :

  > À la fin d'un minuteur lancé par l'utilisateur, le service joue la sonnerie d'alarme jusqu'à ce qu'il l'arrête, cinq minutes au plus par minuteur.

  > L'utilisateur n'entend pas la fin de la cuisson. Le plat peut brûler.

  Vidéo : minuteur « Repos 1 min » d'une recette d'essai, absente du compte de revue, téléphone verrouillé, sonnerie, « Arrêter ». Elle reste à filmer.
- Alarmes exactes, micro, notifications : rien à déclarer, d'après les pages lues.
- Refus à cause de `systemExempted` : nous prévenir avant de changer quoi que ce soit.

### 6. Vue d'ensemble de la publication

**Publication gérée : activée**, avant tout « Envoyer pour examen ». Elle ne retient pas tout : les prix et le retrait de l'app du
store, par exemple, s'appliquent sans attendre.

## App Store Connect

### 1. Confidentialité de l'app

Questions communes à chaque type : liée à l'identité de l'utilisateur, **oui** ; utilisée pour le suivi, **non** ; finalité
**Fonctionnalité de l'app**, seule. Les libellés sont ceux de l'App Store.

| Type | Publié le 6 décembre | À faire |
| --- | --- | --- |
| Coordonnées › Nom | Personnalisation du produit, liée | **Corriger la finalité** : décocher « Personnalisation du produit », cocher « Fonctionnalité de l'app » |
| Coordonnées › Adresse e-mail | Fonctionnalité, liée | Rien |
| Coordonnées › Autres coordonnées | Fonctionnalité, liée | **Retirer** |
| Contenu utilisateur › Autre contenu utilisateur | Fonctionnalité, **non** liée | **Corriger** : liée, **oui** |
| Contenu utilisateur › Photos ou vidéos | Absent | **Ajouter** |
| Localisation › Emplacement précis | Absent | **Ajouter** |
| Identifiants › Identifiant de l'utilisateur | Absent | **Ajouter** |
| Achats › Historique d'achats | Absent | **Ajouter** |
| Données d'utilisation › Interaction avec le produit | Absent | **Ajouter** |

**Ordre des gestes**, car « Publier » agit tout de suite. Si l'on ajoute et retire dans la même modification, Apple publie le retrait
avant que les nouveaux types soient remplis :

1. ajouter les cinq types, répondre à leurs questions, publier ;
2. corriger « Nom » et « Autre contenu utilisateur », publier ;
3. retirer « Autres coordonnées », seul, publier.

Demander à l'utilisateur un seul accord pour ces trois étapes.

- **Nom** : le prénom est montré aux membres d'une liste ou d'un calendrier. Il ne personnalise rien.
- **Autres coordonnées** : c'est « toute autre information permettant de contacter l'utilisateur hors de l'app ». Nous n'en avons pas :
  l'adresse d'une personne invitée relève d'« Adresse e-mail ».
- **Autre contenu utilisateur** : listes, menus et favoris sont rattachés au compte sur le serveur.
- Ne pas ajouter : emplacement approximatif, historique de recherche, données audio, contacts, assistance client, diagnostics.
- Le manifeste de l'app (`PrivacyInfo.xcprivacy`) déclare ces huit types, avec les mêmes réponses.
- Ces corrections valent déjà pour la version en ligne, sauf « Photos ou vidéos », nouveau avec la 1.0.0.
- URL de la politique : `https://parcourses.hadrien.eu/confidentialite/`.

Définitions : [Apple](https://developer.apple.com/app-store/app-privacy-details/).

### 2. Catégorie d'âge

*Informations sur l'app › Catégories d'âge.* Les deux nouvelles questions sont en gras. `fastlane metadata` envoie les mêmes réponses
(`ios/fastlane/age_rating.json`), avec fastlane 2.243.0.

| Question | Réponse |
| --- | --- |
| Contrôles parentaux ; vérification de l'âge | Non |
| Accès web illimité ; réseau social ; messagerie ; publicité | Non |
| Contenu généré par les utilisateurs | **Oui** : les mots du catalogue commun sont proposés à tous |
| **Partage de position** (*Shared Location*) | **Non** : ni la position, ni le magasin, ni les visites ne sont montrés à un autre membre |
| **Rencontres et relations** (*Dating and Relationships*) | **Non** |
| Alcool, tabac ou drogues | **Aucun** : Apple vise la consommation, l'app montre des produits de rayon |
| Tous les autres thèmes (violence, sexualité, peur, médical, bien-être, armes, jeux, concours, coffres à butin) | Aucun ou Non |
| Catégorie Enfants ; relèvement de l'âge | Sans objet |

Résultat attendu : **4+** (il varie selon le pays). Définitions :
[Apple](https://developer.apple.com/help/app-store-connect/reference/app-information/age-ratings-values-and-definitions).

### 3. Statut de commerçant (DSA)

Réservé à l'utilisateur, voir plus haut.

### 4. Version 1.0.0, informations pour la revue

| Champ | Réponse |
| --- | --- |
| Connexion requise | **Oui**. Adresse et code du compte de revue dans leurs champs, jamais dans les notes |
| Coordonnées | À donner par l'utilisateur |
| Publication | **Publier manuellement cette version** |
| Chiffrement | Rien à saisir : la réponse est dans l'app |

Notes :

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

## Ce que nous faisons avant l'envoi

- Publier la politique (`fix/371-confidentialite`), à la date du jour.
- Vérifier le manifeste de confidentialité dans l'archive envoyée.
- Remettre à zéro le compte de revue juste avant chaque soumission, puis tous les quatre jours pendant la revue, avec l'accord de
  l'utilisateur : ses plats ne couvrent que six jours. Commande : `select accounts.reset_review_account(false);`. Sans `false`, le
  relecteur serait déconnecté.
