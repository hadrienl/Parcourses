# App Store : étiquettes de confidentialité (« Confidentialité de l'app »)

Lot 87.8 (#87), état du code au 16 novembre 2026 (`main` à `8fde13e`), complété le 8 décembre 2026 pour les menus et
l'accès des assistants IA (#158, `main` à `b67ff05`). Ce document propose les réponses à donner dans
App Store Connect, à la rubrique *Confidentialité de l'app*. Il suit la même analyse que la section « Sécurité des
données » de Google Play (`docs/play-data-safety.md`) et le manifeste `ios/Parcourses/PrivacyInfo.xcprivacy`, que
vérifie `PrivacyManifestTests` (`ios/ParcoursesTests/AccessibilityTests.swift`).

> **Statut : proposition, à valider par l'utilisateur.** Rien n'est saisi dans App Store Connect.

## Définition d'Apple

D'après Apple, une donnée est « collectée » quand elle quitte l'appareil d'une façon qui permet au développeur ou à
ses partenaires d'y accéder plus longtemps que le temps nécessaire pour répondre à la demande en temps réel. Les
coordonnées envoyées à `nearby_stores` et le texte d'une recherche de magasin ne sont jamais enregistrés : ce ne sont pas
des données collectées. Une visite l'est : elle garde le compte, le magasin (un point précis) et l'heure, donc le lieu où
se trouvait la personne. D'où « Localisation précise » (#371). Il faut quand même le dire dans la politique de confidentialité, ce que fait `/confidentialite/`.

## Réponses proposées

**Collectez-vous des données ?** Oui.
**Suivi (tracking) :** non, pour toutes les données. Pas de SDK publicitaire ni d'analyse, et `NSPrivacyTracking = false`.

Toutes les données ci-dessous sont **liées à l'utilisateur** (rattachées à l'identifiant du compte). Leur seule
finalité est le **fonctionnement de l'app** (*App Functionality*). Il n'y a ni analyse, ni publicité, ni
personnalisation, ni marketing.

| Catégorie App Store | Type | Clé du manifeste | Ce que c'est dans Parcourses |
| --- | --- | --- | --- |
| Coordonnées | Adresse e-mail | `NSPrivacyCollectedDataTypeEmailAddress` | L'adresse du compte, facultative (connexion par code, #87), et celle d'une personne invitée à une liste ou à un calendrier de menus |
| Coordonnées | Nom | `NSPrivacyCollectedDataTypeName` | Le prénom, facultatif, montré aux membres des listes partagées |
| Contenu utilisateur | Autre contenu utilisateur | `NSPrivacyCollectedDataTypeOtherUserContent` | Listes, libellés et quantités, calendriers de menus et leurs recettes (#158), partagés avec les membres invités ; suggestions masquées (#191) et recettes favorites (#235), privées |
| Contenu utilisateur | Photos ou vidéos | `NSPrivacyCollectedDataTypePhotosorVideos` | Les photos des recettes, gardées sur le serveur et rattachées au compte qui les a ajoutées par son assistant (#182) |
| Localisation | Localisation précise | `NSPrivacyCollectedDataTypePreciseLocation` | Les visites : magasin, début et fin, avec le compte. Pas les coordonnées GPS, jamais gardées |
| Identifiants | Identifiant utilisateur | `NSPrivacyCollectedDataTypeUserID` | UUID du compte Supabase (anonyme ou e-mail) |
| Achats | Historique d'achats | `NSPrivacyCollectedDataTypePurchaseHistory` | Les articles cochés en magasin, pendant une visite |
| Données d'utilisation | Interaction avec le produit | `NSPrivacyCollectedDataTypeProductInteraction` | Visites (magasin, début et fin), ordre des coches, et heure de coche des articles d'une liste, même sans magasin |

**Non déclarés :**
- les contacts : jamais lus ;
- les identifiants d'appareil et publicitaires ;
- les diagnostics : ni journal de plantage ni mesure de performance ne sont envoyés ;
- l'historique de recherche : la recherche de magasin n'est pas conservée ;
- l'audio : la dictée des articles (#166) ne l'envoie pas (voir plus bas).

## URL à saisir

- **Politique de confidentialité** (obligatoire) : `https://parcourses.hadrien.eu/confidentialite/`.
- **Suppression du compte** : elle se fait dans l'app (règle 5.1.1(v) de l'App Review), par « Supprimer mes
  données… ». Avec ou sans compte e-mail, le bouton est dans l'onglet « Compte », « Connexion utilisateur » (#336). Un
  relecteur Apple qui se connecte avec un compte de démonstration suit ce chemin. La page `https://parcourses.hadrien.eu/supprimer-mes-donnees/` donne la marche à suivre
  et le recours par e-mail.

## Manifeste de confidentialité

- **App** (`ios/Parcourses/PrivacyInfo.xcprivacy`) : les huit types ci-dessus, sans suivi et sans domaine de suivi.
  `UserDefaults` est déclaré avec la raison `CA92.1` (préférences et curseurs de synchro de l'app). Les dates des
  fichiers sont déclarées avec la raison `C617.1` : le cache des photos de recettes (#182) lit et met à jour la date de
  modification de ses fichiers, dans le conteneur de l'app, pour retirer les moins récemment vues. L'heure de
  démarrage du système est déclarée avec la raison `35F9.1`. Le partage et les liens universels ne collectent pas de nouveau type. L'adresse d'une personne
  invitée relève d'`EmailAddress`, et les listes partagées d'`OtherUserContent`.
- **Widgets** (`ios/ParcoursesWidgets/PrivacyInfo.xcprivacy`) : ils ne collectent rien et n'appellent aucune API à
  raison obligatoire. `PrivacyManifestTests` balaie leur code à chaque test pour le vérifier.

## Preuve d'appareil (#137)

Une fois, au lancement, et pour un compte anonyme seulement, l'app crée une clé dans le Secure Enclave, puis demande à
Apple de l'attester (`DCAppAttestService`, App Attest). C'est le système qui échange avec Apple. L'app envoie ensuite
l'attestation au serveur (Edge Function `attest-device`) : des certificats d'Apple, la clé publique et le défi signé.
Le serveur la vérifie et ne garde que la plateforme et la date, rattachées au compte, jusqu'à sa suppression.

- Aucun type de donnée nouveau : c'est un attribut de l'identifiant utilisateur (`UserID`), déjà déclaré.
- Finalité : *App Functionality*, qui couvre explicitement la prévention de la fraude et la sécurité.
- `PrivacyInfo.xcprivacy` : rien à ajouter. DeviceCheck n'est pas une API à raison obligatoire.

## Menus et assistants IA (#158)

Les calendriers de menus, leurs plats et leurs recettes relèvent d'`OtherUserContent`, l'adresse d'une personne invitée
à un calendrier d'`EmailAddress` : aucun type nouveau, et le manifeste ne change pas. L'app n'embarque aucune IA et
n'envoie rien à un service d'IA.

Les recettes sont écrites par un assistant IA externe (Claude, ChatGPT, Grok…) que l'utilisateur connecte lui-même au
serveur MCP `menus-mcp` (`docs/weekly-menus.md`). Ce n'est ni un sous-traitant ni un partenaire au sens des étiquettes
d'Apple : c'est l'utilisateur qui choisit l'assistant, et les données ne lui parviennent qu'à sa demande. La règle
5.1.2(i) de l'App Review demande en revanche un consentement explicite avant de partager des données personnelles avec
une IA tierce. Ce que fait le code :

- **Consentement** : page `https://parcourses.hadrien.eu/oauth/` (serveur OAuth de Supabase Auth, code d'autorisation et PKCE). Accord donné dans
  l'app (QR code, lien ou code court, `oauth-pairing`), ou sur la page après un code e-mail pour un compte existant ; nom déclaré par l'assistant (enregistrement dynamique, non vérifié) et hôte de retour affichés, un calendrier unique coché d'avance en lecture seule, aucun s'il y en a plusieurs, « Refuser » possible. À chaque reconnexion, dans l'app comme sur la page, les accès actuels sont cochés, à garder ou à modifier (#237)
  (`site/oauth/oauth.js`).
- **Droits** : par calendrier, lecture seule, ou lecture et écriture si la personne le choisit (`menus.agent_grants`) ; lecture des recettes favorites du compte pour tout assistant connecté, sans autorisation à part (#320). Le
  jeton OAuth prend le rôle isolé `menu_agent` (`menus_access_token_hook`), qui n'a que `menus_execute`, limité à huit
  actions (`calendars_list`, `entries_list`, `entry_get`, `entry_create`, `entry_update`, `entry_delete`,
  `favorites_list` et `favorite_get`), et `menu_image_access`, pour ajouter des photos.
  Ni listes, ni partage, ni courses, ni suppression de compte. Le jeton est un JWT Supabase : il porte l'adresse
  e-mail du compte (claim `email`, que le hook ne retire pas), ce que dit la politique. Les droits sur un calendrier sont l'intersection
  du consentement et du rôle actuel, revérifiés à chaque appel (`menus.access`).
- **Révocation** : « Compte » › « Connexion agents » › « Révoquer » (#336, `AgentsView.swift`, `AgentsScreen.kt`) :
  action `agent_revoke`, qui retire le consentement OAuth et toutes les autorisations de cet assistant. La suppression
  du compte les retire aussi (cascade).

La politique de confidentialité (`/confidentialite/`, section « Les assistants IA ») décrit ces trois points et nomme
les services externes.

## Dictée des articles (#166)

Le bouton micro des écrans Liste et Courses (iOS 26 et plus) transforme une phrase dite en articles, relus avant
l'ajout. La reconnaissance se fait **sur l'appareil**, par `SpeechAnalyzer` (`SpeechTranscriber`, ou
`DictationTranscriber` en repli) : l'audio ne quitte pas l'appareil, n'est jamais écrit sur disque, et l'app ne garde
que le texte, qui devient des articles. Seuls ces articles partent au serveur, comme ceux tapés au clavier.

- Aucun type de donnée nouveau : les articles dictés relèvent d'`OtherUserContent`, déjà déclaré. Apple ne demande de
  déclarer un type que s'il est transmis hors de l'appareil.
- Autorisation : `NSMicrophoneUsageDescription` seulement, demandée au premier toucher du micro. Pas de
  `SFSpeechRecognizer`, donc pas de `NSSpeechRecognitionUsageDescription` ni d'audio envoyé à Apple (D4).
- Le modèle de reconnaissance du français est téléchargé une fois par le système (`AssetInventory`), partagé entre
  les apps : l'app n'envoie rien pour l'obtenir.
- `PrivacyInfo.xcprivacy` : rien à ajouter, le micro n'est pas une API à raison obligatoire.

## Signalements et blocages (#173)

Un signalement garde le compte qui signale, le compte signalé et une copie de ce qui est signalé, selon le cas : nom d'une
liste ou d'un calendrier, 50 noms d'articles ou de recettes au plus, prénom, ou mot du catalogue. Ni commentaire de la
personne qui signale, ni adresse e-mail. Il est effacé au bout d'un an ; l'e-mail reçu par l'équipe est effacé à la main au
même terme. Un blocage garde les deux comptes et la date, jusqu'à la suppression de l'un des deux ou un déblocage par l'équipe.

L'e-mail à l'équipe contient la même copie et les identifiants des comptes concernés. Supprimer un compte efface son lien
avec le signalement, pas le signalement ; l'identifiant d'un membre signalé reste alors dans `target_id` jusqu'à l'effacement.

- Aucun type nouveau : `UserID`, `Name` et `OtherUserContent`, déjà déclarés, liés à l'utilisateur, sans suivi.
- Finalité : *App Functionality*, qui couvre la sécurité.
- `PrivacyInfo.xcprivacy` : rien à ajouter.

## Points à revoir si le code change

- Ajouter des notifications push : le jeton d'appareil devient un identifiant à déclarer.
- Ajouter un rapport de plantage (Crashlytics, Sentry…) : déclarer « Diagnostics ».
- Enregistrer les coordonnées GPS : « Localisation précise » est déjà déclarée pour les visites, mais revoir #9 §15 et la politique.
- Faire appeler une IA par l'app ou par le serveur (génération de recettes, par exemple) : ce serait un partage avec
  un tiers choisi par nous, à déclarer, avec un consentement dans l'app avant tout envoi (5.1.2(i)).
- Passer la dictée à une reconnaissance serveur, ou faire découper la phrase par une IA en ligne (#166, §8.3) : l'audio
  ou le texte quitteraient l'appareil, à déclarer (« Audio », ou partage avec un tiers).

## Photos privées de recettes (#182)

Déclarées sous « Photos ou vidéos », liées à l'utilisateur, sans suivi, pour le fonctionnement de l'app : le serveur les garde avec le compte qui les a ajoutées. L'app elle-même n'envoie aucune photo.

Photos ajoutées par un assistant IA autorisé, jamais par l’app, liées au compte pour les fonctionnalités de l’app et partagées avec les proches autorisés. Aucun suivi publicitaire. Le serveur récupère les photos distantes, retire les métadonnées et stocke les variantes en privé. Les fichiers envoyés sont supprimés après traitement, les envois abandonnés après une heure et les variantes sept jours après la disparition du dernier rattachement.
