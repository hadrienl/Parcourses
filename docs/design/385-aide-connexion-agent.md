# Connecter un agent depuis les menus vides (#385)

Conception du 27 décembre 2026, **validée par Hadrien le même jour**, avec les quatre recommandations du § 11.

Maquette : [`385-aide-connexion-agent.html`](385-aide-connexion-agent.html) (un seul fichier : clair, sombre, iPhone, Android, deux thèmes du mois, grand texte). Exemple de vidéo : [`385/claude.mp4`](385/claude.mp4).

## 1. Ce que l'existant change à la demande

1. **Un repas ne peut pas s'ajouter à la main aujourd'hui.** Ni iOS ni Android n'a cette fonction : seuls les agents créent des plats (`calendar_entry_create`). Il n'y a donc aucun accès à préserver. La semaine reste entière sous la carte, et un futur ajout à la main y trouvera sa place, jour par jour.
2. **Un agent est autorisé en lecture seule par défaut.** Qui accepte sans rien changer obtient un agent « connecté » mais incapable de remplir le calendrier. L'aide doit le dire, sinon elle mène à une impasse.
3. **Sans calendrier, l'état vide actuel propose déjà « Connecter mon agent ».** Il reste tel quel : une approbation exige un calendrier. Ce ticket traite le cas suivant, un calendrier sans aucun plat, qui montre aujourd'hui sept « Soirée libre ».

## 2. Menus vides

Une carte se pose entre la navigation de semaine et les jours. Rien n'est retiré : calendrier, semaines, jours, « Faire les courses », menu « … ».

« Vide » veut dire **aucun plat dans tout le calendrier choisi**, passé et futur compris, et non dans la seule semaine affichée. Une semaine libre dans un calendrier utilisé n'appelle pas d'aide.

| Situation, dans l'ordre | Affichage |
| --- | --- |
| Sans compte, session perdue sans données gardées, ou aucun calendrier | Écrans actuels |
| Au moins un plat dans le calendrier choisi | Semaine, sans carte |
| Calendrier partagé avec moi, rôle lecteur | Semaine, sans carte : mon agent n'aurait pas le droit d'y écrire |
| État des agents inconnu (jamais reçu, ancien cache, ancien serveur) | Semaine, sans carte |
| Aucun agent connecté | Carte **Connecter** |
| Au moins un agent peut écrire dans ce calendrier | Carte **Demander** |
| Agents connectés, aucun ne peut écrire dans ce calendrier | Carte **Lecture seule** |

- **Agent connecté** : mes propres agents, ceux de « Agents connectés », sauf les jetons expirés et les clients supprimés. Les agents des autres membres ne comptent pas et ne sont pas révélés.
- **Hors ligne** : le dernier état reçu décide, sous « Hors connexion · dernière version reçue ». Le bouton marche, le pas à pas se lit, la vidéo est annoncée indisponible.
- **Changement en direct** : la carte suit la relecture des menus (3 s). Une connexion approuvée depuis l'ordinateur se voit donc sur le téléphone, et le premier plat fait disparaître la carte. Si la semaine en cours est affichée et qu'aucun plat n'y tombe, l'écran passe à la semaine du prochain plat à venir ; des plats passés seuls ne le font pas bouger.
- **Pas de « connecté » avant l'heure** : les droits sont écrits dès l'accord, avant que l'agent ouvre sa session. La carte dit donc « peut remplir ce calendrier », vrai dans les deux cas ; « est connecté » reste réservé à l'approbation confirmée.
- **Donner l'écriture** : pour un seul agent OAuth, le bouton de la carte Lecture seule demande une confirmation, puis appelle `agent_grant`, l'action que la page du site utilise déjà. Elle remplace tous les droits de l'agent : l'app relit d'abord `snapshot` et renvoie la liste complète, avec ce seul changement. Lecture en échec : rien n'est envoyé. Un jeton ne peut pas changer de droits : il faut en créer un autre.
- **Pas de bouton pour masquer** : la carte part au premier plat.
- Une invitation à un calendrier reste au-dessus.

## 3. Page « Connexion agents »

Les lignes, leur ordre et leurs textes ne changent pas. Une phrase s'ajoute sous « Connecter un agent ».

Page de Claude, Grok et ChatGPT, de haut en bas : **vidéo** (nouveau), premier paragraphe (`intro` ; ceux de Grok et de ChatGPT passent en français), actions et notes actuelles, **pas à pas** (nouveau). La vidéo est une ligne compacte, pour ne pas repousser l'action. « Autre agent » ne change pas.

## 4. Retour après la connexion

1. Approbation : une phrase s'ajoute sous « Autoriser l'écriture ». Le réglage reste éteint par défaut.
2. Après « Autoriser », le suivi actuel (`followDelivery`) ne change pas.
3. Une fois « Claude est connecté. » confirmé, et si l'écriture est accordée : la demande à copier, « Copier la demande », « Voir mes menus », et « Fermer » comme aujourd'hui. « Voir mes menus » ferme aussi le navigateur intégré d'iOS.
4. En lecture seule : « Claude est connecté. », puis la phrase de lecture seule. Pas de demande à copier, elle échouerait.
5. Accord enregistré mais non confirmé : texte actuel, sans suite proposée.

## 5. Textes

Mêmes textes sur les deux plateformes. `{agent}` est le nom reçu du serveur, « Votre agent » s'il manque.

| Endroit | Texte |
| --- | --- |
| Carte Connecter, titre | Vos menus, préparés par votre agent IA |
| Carte Connecter, texte | Demandez vos repas à Claude, Grok ou ChatGPT. L'agent choisit les recettes et les pose ici, jour par jour. |
| Carte Connecter, bouton | Connecter un agent |
| Carte Demander, titre | {agent} peut remplir ce calendrier · *plusieurs :* Vos agents peuvent remplir ce calendrier |
| Carte Demander, texte | Demandez-lui vos repas, ils arriveront ici. · *plusieurs :* Demandez vos repas à l'un d'eux, ils arriveront ici. |
| Demande à copier | Prépare cinq dîners à partir de demain et ajoute-les à mon calendrier Parcourses. |
| Bouton, puis confirmation | Copier la demande · Demande copiée |
| Carte Lecture seule, titre | {agent} ne peut pas encore ajouter de plats · *plusieurs :* Vos agents ne peuvent pas encore ajouter de plats |
| Carte Lecture seule, texte | Il lit ce calendrier, sans pouvoir le modifier. Vous pouvez lui en donner le droit ici. · *sans accès à ce calendrier :* Il n'a pas accès à ce calendrier. Vous pouvez le lui donner ici. · *plusieurs agents :* Donnez l'écriture à l'un de vos agents en le connectant de nouveau. · *un jeton, ou seulement des jetons :* Les droits d'un jeton ne changent pas. Créez-en un autre, avec l'écriture. |
| Carte Lecture seule, bouton | Autoriser l'écriture · *plusieurs agents, ou un jeton :* Voir mes agents (ouvre « Connexion agents ») |
| Confirmation de l'écriture | Autoriser {agent} à ajouter, modifier et supprimer des plats dans « {calendrier} » ? · Annuler · Autoriser |
| Échec de l'écriture | Le droit n'a pas pu être donné. Vérifiez la connexion, puis réessayez. |
| Sous « Connecter un agent » | Claude, Grok et ChatGPT ont chacun leur pas à pas. |
| Ligne vidéo | Voir comment ça marche · {seconds} secondes, sans paroles |
| Vidéo hors ligne | Vidéo indisponible hors connexion · Suivez le pas à pas ci-dessous. |
| Vidéo en échec | La vidéo n'a pas pu s'ouvrir. Suivez le pas à pas ci-dessous. |
| Sous le lecteur | Les écrans de {agent} peuvent avoir changé. Le pas à pas écrit est sur la page précédente. |
| Sous « Autoriser l'écriture » | Nécessaire pour que l'agent ajoute des plats. |
| Connexion confirmée | Demandez-lui maintenant : · Copier la demande · Voir mes menus |
| Connexion confirmée, lecture seule | {agent} peut lire vos menus, sans les modifier. |
| Page de Claude, note ajoutée | Claude gratuit : un seul connecteur personnalisé à la fois. |

La ligne vidéo n'apparaît que pour un agent dont la vidéo est publiée.

### Pas à pas

L'app n'est distribuée qu'en France : tout est en français, textes, vidéos et noms de boutons (demande de Hadrien, 27 décembre). Libellés pris dans les aides officielles en français ; ceux qui n'y sont pas sont listés au § 6.

**Claude** (téléphone ou ordinateur). Premier paragraphe inchangé.

1. Touchez « Ajouter à Claude ». Connectez-vous à Claude si besoin.
2. Une fenêtre s'ouvre pour ajouter un connecteur personnalisé. Le nom et l'adresse sont déjà remplis : touchez « Ajouter ». *Si Claude affiche « Continuer », touchez-le d'abord.*
3. Touchez « Connecter ». La page de Parcourses s'ouvre.
4. Touchez « Ouvrir dans Parcourses ». *Sur un ordinateur : scannez le QR code, ou saisissez le code dans « Approuver une connexion ».*
5. Dans Parcourses, vérifiez que votre calendrier est coché, activez « Autoriser l'écriture », confirmez que vous avez lancé la connexion, puis « Autoriser ». *Sans l'écriture, l'agent lit vos menus mais ne peut rien y ajouter.*
6. Dans une conversation avec Claude, demandez vos repas. *Claude peut vous demander d'accepter chaque ajout. S'il ne trouve pas Parcourses : « + », « Connecteurs », puis activez Parcourses.*
7. Retrouvez vos repas dans l'onglet Menus de Parcourses.

**ChatGPT** (chatgpt.com seulement). Premier paragraphe : « Sur chatgpt.com, avec ChatGPT Business, Enterprise ou Edu : Plugins, « + », puis « Ajouter un serveur MCP personnalisé ». Collez l'adresse ci-dessous et choisissez l'authentification OAuth. »

1. Touchez « Partager l'adresse » et envoyez-la à votre ordinateur.
2. Sur l'ordinateur, dans chatgpt.com, ouvrez « Plugins », puis « + » et « Ajouter un serveur MCP personnalisé ».
3. Nommez-le Parcourses, collez l'adresse sous « Connexion » et choisissez l'authentification OAuth.
4. Cochez « Je comprends et souhaite continuer », puis « Créer en tant que plugin ».
5. Choisissez « Installer le plugin », puis « Connecter ».
6. La page de Parcourses s'ouvre. Approuvez depuis l'app : QR code, ou code à saisir dans « Approuver une connexion ».
7. Dans Parcourses, vérifiez que votre calendrier est coché, activez « Autoriser l'écriture », confirmez que vous avez lancé la connexion, puis « Autoriser ». *Sans l'écriture, l'agent lit vos menus mais ne peut rien y ajouter.*
8. Dans une nouvelle conversation, tapez @, choisissez Parcourses et demandez vos repas. *ChatGPT peut vous demander de confirmer chaque ajout.*
9. Retrouvez vos repas dans l'onglet Menus de Parcourses.

**Grok** (grok.com). Premier paragraphe : « Sur grok.com/connectors, ajoutez un nouveau connecteur personnalisé. Collez l'adresse ci-dessous, puis connectez-vous à Parcourses et choisissez vos calendriers. »

1. Touchez « Copier l'adresse ».
2. Dans un navigateur, ouvrez grok.com/connectors et connectez-vous à Grok.
3. Ajoutez un nouveau connecteur, puis choisissez un connecteur personnalisé. *Si Grok s'affiche en anglais : « New Connector », puis « Custom ».*
4. Collez l'adresse de Parcourses et lancez la connexion.
5. La page de Parcourses s'ouvre. Approuvez depuis l'app : QR code, ou code à saisir dans « Approuver une connexion ».
6. Dans Parcourses, vérifiez que votre calendrier est coché, activez « Autoriser l'écriture », confirmez que vous avez lancé la connexion, puis « Autoriser ». *Sans l'écriture, l'agent lit vos menus mais ne peut rien y ajouter.*
7. Dans une conversation avec Grok, demandez vos repas.
8. Retrouvez vos repas dans l'onglet Menus de Parcourses.

## 6. Ce que dit la documentation officielle (lue le 27 décembre 2026)

| | Claude | ChatGPT | Grok |
| --- | --- | --- | --- |
| Offre | Toutes ; gratuit : un seul connecteur personnalisé. Team et Enterprise : ajout par un propriétaire | Business et Enterprise/Edu | « Available to all Grok users » pour les connecteurs en général ; rien par offre pour un serveur personnalisé |
| Ajout | claude.ai ou l'app de bureau | Web seulement (« No - web only ») | Décrit sur grok.com/connectors |
| Usage sur mobile | Oui, une fois ajouté | Non précisé | Non précisé |
| Équipe | Chaque membre clique « Connect » ensuite | Business : ajout et publication par les administrateurs | Administrateur sur console.x.ai, puis chaque membre se connecte |
| Écriture | Accord demandé selon les réglages de l'outil | Confirmation par défaut | Non précisé |

Sources : [Claude, aide](https://support.claude.com/en/articles/11175166-get-started-with-custom-connectors-using-remote-mcp), [Claude, connecteur hors annuaire](https://claude.com/docs/connectors/custom/remote-mcp), [Claude, premiers pas](https://claude.com/docs/connectors/getting-started.md) ; [ChatGPT, aide](https://help.openai.com/en/articles/12584461), [ChatGPT, guide](https://developers.openai.com/api/docs/guides/developer-mode), [ChatGPT, connexion d'un plugin](https://developers.openai.com/apps-sdk/deploy/connect-chatgpt) ; [Grok, connecteurs](https://docs.grok.com/grok/connectors), [Grok, équipes](https://docs.grok.com/grok/connector-management).

**Libellés français.** Confirmés par l'aide en français :

- [Claude](https://support.claude.com/fr/articles/11175166-commencer-avec-les-connecteurs-personnalises-utilisant-mcp-distant) : « Ajouter un connecteur personnalisé », « Continuer », « Ajouter », « Connecter », « + », « Connecteurs », « Toujours autoriser ».
- [ChatGPT](https://help.openai.com/fr-fr/articles/12584461) (page traduite automatiquement) : « Plugins », « Ajouter un serveur MCP personnalisé », « Connexion », « Je comprends et souhaite continuer », « Créer en tant que plugin », « @ » ; « Installer le plugin » et « Connecter » dans [cette page](https://help.openai.com/fr-fr/articles/20001256).

À vérifier à l'écran :

- Claude : le titre de la fenêtre ouverte par notre lien, les noms des champs (nom, adresse), la présence de « Continuer » avec un lien déjà rempli, le bouton d'accord avant un ajout.
- ChatGPT : le nom des champs (nom, adresse, authentification) et le bouton d'accord avant un ajout.
- Grok : tout. Aucune aide en français ; les étapes décrivent le geste, et une note donne les deux libellés anglais connus.

**Non vérifié :**

- Aucun parcours n'a été essayé : aucun compte réel n'a été ouvert. **Pour Grok, personne ne l'a encore fait avec Parcourses.**
- Claude : le lien pré-rempli, documenté au 7 décembre (#158), n'est pas décrit dans les pages relues.
- ChatGPT : l'aide ne cite plus Pro. Notre texte « ChatGPT Pro : lecture seule » n'est donc plus confirmé. Il reste en place dans les deux apps, inchangé par #385 ; à revoir à part.
- ChatGPT : le moment exact où s'ouvre la page de Parcourses (création ou installation du plugin) n'est pas décrit.
- Grok : l'aide dit « complete any required authentication », sans citer OAuth pour un serveur personnalisé.

## 7. Vidéos

| | Enregistrement réel | Animation fabriquée par nous |
| --- | --- | --- |
| Fidélité | Exacte le jour même | Schéma : mêmes boutons, mêmes mots, décor simplifié |
| Vie privée | Adresse, avatar, conversations et notifications à masquer | Rien à masquer |
| Mise à jour | Tout refaire, avec un compte de chaque offre (Business pour ChatGPT) | Changer un texte, relancer un script (une minute environ) |
| Lisibilité sur téléphone | Un écran d'ordinateur y devient illisible | Conçue pour cette taille |
| Poids, première version de 30 s | Quelques Mo (estimation) | 0,3 Mo (mesuré) |
| Marques | Interface d'un tiers reproduite | Ni logo, ni copie d'écran |

**Recommandation : l'animation**, une par agent, à partir du même gabarit.

- **Format** : 720 × 900, H.264, 24 images/s, 53 s pour Claude et 59 s pour ChatGPT, 60 s au plus, moins de 1,5 Mo.
- **Musique** (fournie par Hadrien, 27 décembre) : AAC stéréo, environ -24 LUFS, fondu de sortie de 1,5 s, sans paroles. La vidéo se comprend sans le son. Elle démarre sans son si le téléphone est en silencieux, ou si une musique, une alarme ou un autre son est en cours, qui continue. La maquette garde la première vidéo, muette, et les anciens textes ; `guides.json` fait foi.
- **Sous-titres** : dans l'image, en haut, car les commandes du lecteur couvrent le bas. Le pas à pas en est l'équivalent en texte.
- **Hébergement : le site**, à adresse fixe (`https://parcourses.hadrien.eu/aide/agents/claude.mp4`). Une correction se publie sans passer par les stores. L'image d'attente est dans l'app, donc visible hors ligne. Dans l'app, il faudrait une mise à jour à chaque changement d'un agent.
- **Lecture** : après un toucher, en plein écran, avec le lecteur du système. Jamais de démarrage seul ni de boucle. La musique en cours continue, à condition de le demander : session audio `ambient` sur iOS, `AUDIOFOCUS_NONE` sur Android. Rien n'est téléchargé avant le toucher.
- **Réduire les animations** : comme rien ne démarre seul, le réglage est respecté ; la vidéo n'a que des fondus, aucun déplacement de plan.
- **Suivi** : relire les trois aides à chaque version de l'app, et dès qu'un utilisateur signale un écart. La phrase sous le lecteur prévient déjà.
- **Vie privée** : la vidéo ne transmet que ce que voit tout hébergeur (adresse IP). Relire la page de confidentialité avant publication.

Les vidéos de Claude et de ChatGPT sont faites d'après la documentation (#389), et restent à comparer aux écrans réels. **Celle de Grok attend un essai réel** ; d'ici là, sa page n'a que le pas à pas.

### Ce que Hadrien devrait enregistrer

Rien à publier. Trois essais servent de référence, avec un calendrier de test et les notifications coupées :

1. **Grok, indispensable** : de « New Connector » au premier plat ajouté. Noter l'offre du compte, chaque libellé, et si l'ajout marche depuis le téléphone.
2. **Claude, sur iPhone, une minute** : de « Ajouter à Claude » au premier plat. But : confirmer les libellés français et l'éventuel bouton « Continuer ».
3. **ChatGPT, seulement avec un compte Business ou Enterprise** : la fenêtre « Ajouter un serveur MCP personnalisé », puis l'installation du plugin. Sans ce compte, publier avec la phrase « peuvent avoir changé ».

## 8. Accessibilité

- Carte : illustration ignorée, titre en en-tête, puis texte, puis bouton. Elle est lue après la semaine affichée et avant les jours.
- Une carte qui apparaît ou change pendant la relecture n'est pas annoncée et ne déplace pas le focus. « Demande copiée » est annoncé.
- Ligne vidéo, une seule cible : « Voir comment ça marche, vidéo de {seconds} secondes, sans paroles ». Indication : « Le pas à pas écrit dit la même chose. »
- Pas à pas : chaque étape est lue en une fois, « Étape 2 sur 7 : … ».
- Grand texte : vignette au-dessus du texte, boutons sur plusieurs lignes, rien de tronqué. Cibles de 44 pt et 48 dp.
- Couleurs : uniquement celles de `Kitchen`, donc thèmes du mois, sombre et contraste augmenté compris. L'illustration repose sur `band`, car son calendrier blanc se perdrait sur `card`.

## 9. Découpage

**Lot 1, serveur.** L'action `snapshot` gagne `agents`, voir le contrat au § 12. Une seule lecture donne plats et agents : pas d'appel de plus, pas de carte qui clignote, et l'état est gardé hors ligne avec le reste. Fait par #388.

**Lot 2, site.** Vidéos dans `site/aide/agents/`. La page d'aide publique reste dans #171, qui réutilisera vidéos et textes.

**Lot 3, iOS et Android, en même temps.** Mêmes noms :

- `MenusAgentCard` (`connect`, `ask`, `readOnly`, ou aucune carte), règle pure du § 2, avec des vecteurs partagés dans `shared/test-vectors/menus-agent-card/` ;
- `AgentGuide` : premier paragraphe, étapes, durée et adresse de la vidéo de chaque `AgentClient` ;
- `agent_grant` appelé depuis l'app, sans changement du serveur ;
- iOS : `MenusView`, `AgentConnectDetail`, `PairingView`, lecteur `AVPlayerViewController` ;
- Android : `MenusView`, `AgentStepsScreen`, `PairingDialog`, lecteur `VideoView`, sans dépendance nouvelle ;
- identifiants : `menusAgentCard`, `menusAgentCardAction`, `agentsVideo`, `agentsStep.<n>`, `pairingCopyRequest`, `pairingShowMenus` ;
- une ligne dans `SYNC.md`.

## 10. Tests

- **Serveur** : `agents` vide, OAuth, jeton valide, expiré, révoqué, droits par calendrier ; jamais les agents d'un autre membre.
- **Vecteurs partagés** : chaque ligne du tableau du § 2, plusieurs agents, champ absent, plat dans une autre semaine.
- **Écriture donnée depuis la carte** : autres calendriers de l'agent gardés, refus, hors ligne, jeton.
- **Écrans** : trois cartes, trois pas à pas, hors ligne, vidéo en échec, connexion confirmée avec et sans écriture ; captures claires, sombres et à 200 %.
- **Parcours** : menus vides, « Connecter un agent », page de Claude, retour ; puis premier plat reçu et carte disparue. Faux serveur, vidéo locale.
- **Non-régression** : état sans calendrier, « Connexion agents », approbation, jetons.
- **À la main** : VoiceOver et TalkBack sur les trois cartes et le lecteur ; vidéo avec une musique en cours, en mode silencieux et en vibreur.

## 11. Choix, validés comme recommandés

1. **Ajouter un repas à la main.** La fonction n'existe pas. Recommandation : un ticket à part, car il faut un formulaire de recette sur les deux apps. #385 n'attend pas.
2. **« Autoriser l'écriture » par défaut.** Recommandation : la laisser éteinte, avec la phrase qui explique à quoi elle sert. L'accès reste un choix.
3. **Vidéos.** Recommandation : animations faites par nous, hébergées sur le site.
4. **Grok.** Recommandation : publier son pas à pas maintenant, sa vidéo après un essai réel.

## 12. Contrat figé

### `snapshot.agents`

```json
"agents": [
  { "client_id": "…", "name": "Claude", "kind": "oauth",
    "calendars": [{ "id": "<uuid>", "writable": true }] }
]
```

| Champ | Règle |
| --- | --- |
| `agents` | Agents du compte qui lit : clients OAuth non supprimés ayant au moins un droit, et jetons personnels ni révoqués ni expirés. `[]` : aucun |
| `client_id` | Celui de `agent_grants` ; `pat:<id>` pour un jeton |
| `name` | Nom du client ou du jeton ; `null` s'il manque |
| `kind` | `oauth` ou `token` |
| `calendars` | Seulement les calendriers encore accessibles au compte ; `[]` possible. `writable` tient compte du rôle actuel du compte : un éditeur devenu lecteur donne `false` |
| Ordre | Agents par `client_id`, calendriers par `id` : deux lectures sans changement sont identiques |

- **Champ absent = inconnu** (serveur pas encore à jour, cache antérieur) : aucune carte. Un champ illisible est traité de même, sans rendre l'instantané illisible. Jamais lu comme `[]`.
- Les apps 1.0.0 ignorent le champ.
- Rien ne change dans `agent_grants`, `agent_grant` ni les autres actions.

### Donner l'écriture

`agent_grant`, `{ "client_id": …, "calendars": [{ "id", "writable" }], "request_id": … }`, après une relecture réussie de `snapshot`, avec `grantCalendars` (vecteurs `002`). Seulement si l'agent relu est toujours `oauth` et sans écriture ici. Puis relecture des menus.

### Textes et règles partagés

- `shared/test-vectors/menus-agent-card/` : carte (textes compris), droits envoyés, semaine à montrer. Référence : `shared/reference/menus_agent_card.ts`.
- `shared/test-vectors/agent-guide/guides.json` : premier paragraphe, pas à pas, adresse et durée des vidéos, demande à copier.
- Ces fichiers font foi en cas d'écart avec le § 5. Apostrophes courbes.
- Images d'attente : `docs/design/385/claude.jpg` et `chatgpt.jpg` (ce dernier arrive avec #389), à copier dans les apps.
- Les apps ne sont pas publiées avant les vidéos : leurs adresses doivent répondre.
