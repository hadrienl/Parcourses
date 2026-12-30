# #400 : référencer Parcourses dans l'annuaire de connecteurs de Claude

> Dossier préparé le 30 décembre 2026. **Rien n'a été envoyé à Anthropic** : le dépôt sera fait par l'éditeur.
> Décisions de l'éditeur inscrites le même jour (§ 9).
> Documentation officielle lue le même jour (§ 10). Aucun compte n'a servi : les écrans du formulaire n'ont pas été vus,
> seulement leur description.
>
> **[Doc]** : écrit dans la documentation officielle. **[Déduit]** : notre lecture, à confirmer.

## 1. En bref

- La voie est ouverte : toute offre Claude payante peut déposer un connecteur. Une analyse automatique l'approuve par
  défaut avec le label « Community » ; c'est ensuite à nous de toucher **Publish**. [Doc]
- Côté serveur, l'essentiel est en place : OAuth, titres et annotations des dix outils, politique de confidentialité.
- **Reste à faire avant le dépôt**, dans deux tickets à part : rendre les photos facultatives (#405, § 3) et publier la
  page d'aide (#406, § 6.4), qui répond encore 404.
- **Tout est tranché** (§ 9) : l'adresse `supabase.co` est gardée (§ 4) et la fiche s'appellera définitivement
  `parcourses`.
- L'examinateur peut appeler les outils **sans code reçu par e-mail ni app**, avec un jeton personnel (§ 5). L'envoi de
  photo demande un essai à part.
- Un simple membre Team ou Enterprise ne pourra toujours pas ajouter le connecteur seul : un propriétaire, ou sur
  Enterprise un membre qui gère les bibliothèques, doit le faire. Sur Team, la fiche lui donne un bouton pour le
  demander ; sur Enterprise, ce peut être une simple note. [Doc]

## 2. Exigences

✅ rempli · ❌ manquant · 🟠 à faire, à surveiller ou à vérifier

### Compte et dépôt

| Exigence | État | Preuve ou remarque |
| --- | --- | --- |
| Offre Pro, Max, Ultra, Team ou Enterprise ; sur Team et Enterprise, être propriétaire (ou, sur Enterprise, avoir la permission « Directory ») [Doc] | 🟠 | Décidé : dépôt par l'éditeur, depuis son compte Claude **personnel** payant. La fiche appartient à l'organisation qui la dépose [Doc]. Offre à vérifier le jour du dépôt |
| Accepter les conditions et la politique de l'annuaire [Doc] | 🟠 | Engagement de l'éditeur : l'éditeur **indemnise** Anthropic en cas de réclamation liée au connecteur, lui accorde une licence sur le logo et les textes, répond aux failles signalées et respecte ses règles de marque (aucun partenariat suggéré). À lire avant de déposer |
| Aucune preuve de propriété du domaine pour l'annuaire [Doc] | ✅ | Elle n'est demandée que pour le statut « Verified » de l'organisation, facultatif |

### Serveur et connexion

| Exigence | État | Preuve ou remarque |
| --- | --- | --- |
| Serveur distant en HTTPS, transport « Streamable HTTP » [Doc] | ✅ | `menus-mcp` répond en ligne ; `POST` et JSON, sans SSE |
| OAuth 2.0 avec certificats reconnus [Doc] | ✅ | Supabase Auth |
| `401` avec `resource_metadata` [Doc] | ✅ | Vérifié en ligne le 30 décembre |
| `resource` identique à l'adresse saisie, chemin compris [Doc] | ✅ | Vérifié en ligne. **Ne le serait plus** avec un domaine propre sans changement de code (§ 4) |
| Métadonnées du serveur d'autorisation, PKCE S256 annoncé [Doc] | ✅ | Vérifié en ligne : `code_challenge_methods_supported` contient `S256` |
| Enregistrement du client : DCR ou CIMD [Doc] | ✅ | `registration_endpoint` présent, donc DCR. CIMD n'est pas annoncé. La documentation le préfère en cas de fort trafic, car DCR crée un client à chaque connexion : non bloquant |
| Retour `https://claude.ai/api/mcp/auth_callback` accepté [Doc] | ✅ | Claude déclare son adresse par DCR. Web, bureau, téléphone et Cowork ont la même [Doc]. Connexion Claude déjà en service (#335) |
| Retour local de Claude Code, port libre [Doc] | 🟠 | Supabase exige une adresse exacte [Doc Supabase]. Avec DCR, Claude Code devrait déclarer la sienne à chaque fois [Déduit] : à essayer une fois |
| Hôte de retour visible sur la page d'accord [Doc] | ✅ | « Retour vers … », `site/oauth/oauth.js:196`, et dans l'app |
| Jetons renouvelés, réponses en moins de 10 s [Doc] | 🟠 | Assuré par Supabase Auth, non mesuré ici. À observer pendant l'essai du § 7 |
| Domaine du serveur : « should match your service » [Doc] | 🟠 | Conseillé, pas exigé. Voir § 4 |

### Outils

| Exigence | État | Preuve ou remarque |
| --- | --- | --- |
| `title` sur chaque outil [Doc] | ✅ | Dix sur dix, `toolMeta` dans `protocol.ts`, vérifié par un test |
| `readOnlyHint` ou `destructiveHint` [Doc] | ✅ | Tableau ci-dessous |
| Lecture et écriture séparées, écriture par action [Doc] | ✅ | Créer, modifier et supprimer sont trois outils |
| Noms de 64 caractères au plus [Doc] | ✅ | Le plus long en a 21 |
| Erreurs utiles, pas génériques [Doc] | 🟠 | Un champ de recette refusé est nommé. **Corrigé dans cette PR** : « Missing or unknown argument » nomme maintenant l'argument (à déployer). Restent `operation_failed` et « Service temporarily unavailable », rares. Améliorable à part : rendre les erreurs d'arguments en résultat `isError`, comme le demande la spécification MCP 2025-11-25 |
| Chaque outil réussit avec des paramètres valides [Doc] | 🟠 | Vrai pour neuf outils ; `image_upload_complete` dépend de l'envoi du fichier. L'envoi de photo passe par un `PUT` vers notre serveur entre `image_upload_create` et `image_upload_complete`. Dans une conversation Claude, l'accès réseau est limité par défaut : il échouera sans doute, et le second outil répondra `upload_missing` [Déduit, à essayer] |
| Réponses de taille raisonnable [Doc : environ 150 000 caractères au plus] | 🟠 | `calendar_entries_list` rend les recettes entières, sur 367 jours au plus : une longue période très remplie pourrait dépasser. Sans effet sur une semaine. À suivre dans un autre ticket |
| Descriptions étroites, sans consigne de comportement ni appel à d'autres outils [Doc] | 🟠 | Corrigé par #405, voir § 3 |
| Posséder ou contrôler les ressources que le serveur va chercher [Doc, politique 3.F] | 🟠 | Voir § 3 |
| Respecter la propriété intellectuelle [Doc, politique 1.F] | 🟠 | Photos trouvées sur internet : traité par #405, voir § 3 |
| Règles d'usage de Claude et pays pris en charge [Doc, politique 1.A] | ✅ | Des menus et des recettes, aucun usage à haut risque ; distribution en France |
| Sobriété en jetons [Doc, politique 5.B] | 🟠 | Les dix outils pèsent environ 19 000 caractères et les instructions 6 300. Rien de chiffré dans la règle ; les raccourcir serait un plus |
| Pas de transfert d'argent, de publicité, ni de génération d'image, de son ou de vidéo [Doc] | ✅ | Le serveur range des photos, il n'en crée pas |
| Ne pas lire la mémoire ni l'historique de Claude, ne pas garder la conversation [Doc] | ✅ | Seuls les arguments des outils arrivent. Le journal des modifications garde les recettes écrites, pour qu'un renvoi ne compte qu'une fois : c'est dit dans la politique de confidentialité |

| Outil | Titre | Lecture seule | Destructif |
| --- | --- | --- | --- |
| `calendars_list` | Lister les calendriers | oui | non |
| `calendar_entries_list` | Lire les menus d'une période | oui | non |
| `calendar_entry_get` | Lire une recette | oui | non |
| `recipe_favorites_list` | Lire mes favoris | oui | non |
| `recipe_favorite_get` | Lire un favori | oui | non |
| `calendar_entry_create` | Ajouter un plat | non | non |
| `calendar_entry_update` | Modifier un plat | non | oui |
| `calendar_entry_delete` | Supprimer un plat | non | oui |
| `image_upload_create` | Préparer un envoi | non | non |
| `image_upload_complete` | Valider une photo | non | non |

La liste de contrôle demande `destructiveHint: true` pour ce qui « modifie ou supprime » des données. Un ajout ne
remplace rien : nous gardons `false`, le sens de la spécification MCP [Déduit]. Si le formulaire le signale, passer
`calendar_entry_create` à `true` est un changement d'un mot, au prix d'une confirmation possible à chaque plat.

### Pages et fiche

| Exigence | État | Preuve ou remarque |
| --- | --- | --- |
| Politique de confidentialité : collecte, usage, durée, partage, contact [Doc] | ✅ | <https://parcourses.hadrien.eu/confidentialite/>, version du 27 décembre 2026, section « Les assistants IA » |
| Documentation publique : fonctionnement, but, dépannage ; au plus tard le jour de la publication [Doc] | ❌ | `/aide/` et `/aide/agents/` répondent 404 ; seules deux vidéos y sont. Page à publier par #406, contenu au § 6.4 |
| Contact d'assistance et voie pour signaler une faille [Doc] | ✅ | `parcourses@hadrien.eu`, déjà public. À écrire aussi sur la page d'aide |
| Icône [Doc : demandée, sans format précisé] | ✅ | `ios/Parcourses/Assets.xcassets/AppIcon.appiconset/AppIcon.png` (1024 × 1024) et `site/icon.svg` |
| Trois exemples de demandes au moins [Doc] | ✅ | § 6.2 |
| Captures [Doc : 3 à 5, pour les MCP Apps seulement] | ✅ | **Aucune à fournir** : Parcourses n'affiche pas d'interface dans Claude |
| Compte de test avec des données d'exemple [Doc] | 🟠 | Exigé par la politique (3.D) ; « Community listings don't need a test account » selon le guide de test. Le préparer quand même (§ 5) |
| Chaque outil essayé par nous dans Claude [Doc] | 🟠 | À faire et à attester au dépôt (§ 7) |
| Langue de la fiche | ✅ | Aucune page lue n'impose l'anglais ni ne décrit de fiche traduite. Décidé : français, avec un résumé en anglais |

### Téléphone, Team et Enterprise

- L'annuaire est le même sur le web, le bureau, le téléphone, Claude Code et Cowork, et l'app mobile accepte les
  connecteurs distants. [Doc] **Ce qui se passe quand on ouvre le lien d'une fiche sur un téléphone n'est pas décrit** :
  à essayer avant de changer le bouton (§ 8).
- **Team** : un membre voit **Request** ; sa demande part aux propriétaires. **Enterprise** : il voit **Request** ou
  une note l'invitant à demander à un propriétaire. [Doc]
- **Propriétaire** : **Connect for your team**, ou **Connect just for me** pour essayer seul. Chaque membre se connecte
  ensuite avec son propre compte Parcourses. [Doc]
- L'échec vu sur un téléphone Android **venait du compte Team, pas du téléphone** : sur le même appareil, « Ajouter à
  Claude » fonctionne avec un compte personnel (confirmé par l'éditeur le 30 décembre). Le rôle de la
  personne dans l'équipe n'est pas connu. La documentation donne une explication possible : sur Team et Enterprise, un
  membre sans rôle de gestion ne peut pas ajouter de connecteur personnalisé. [Doc] La fiche ne lèvera pas cette
  limite, mais elle devrait la dire plus clairement, avec **Request** ou une note. [Déduit]

## 3. Point sensible : les photos

**Décidé le 30 décembre : les photos deviennent facultatives pour tous les agents.** Le changement est fait dans #405,
pas dans cette PR. Ce qui suit décrit le serveur avant #405.

Trois règles sont en jeu.

1. **Consigne.** Les instructions du serveur disent « donnez à chaque recette une photo […] Cherchez une adresse HTTPS
   directe », et le champ `image` parle d'une « adresse trouvée par recherche ». Claude est donc poussé vers la
   recherche web sans que la personne l'ait demandé. La liste de contrôle refuse les descriptions qui font appeler
   « external software or tools the user didn't request ». [Doc] Elle vise les descriptions d'outils ; les instructions
   du serveur seront sans doute lues de la même façon. [Déduit]
2. **Source.** `contentUrl` fait télécharger par notre serveur une image d'un site tiers. La politique demande de
   posséder ou de contrôler « any external resources it retrieves or renders » (3.F). Lue à la lettre, elle l'interdit.
3. **Droits.** Le connecteur ne doit pas enfreindre la propriété intellectuelle d'autrui (1.F). Or rien ne garantit la
   licence d'une photo trouvée en ligne.

**Ce que #405 change**

- L'agent ne cherche plus de photo de lui-même. Si l'utilisateur en veut une, il donne l'adresse HTTPS directe d'une photo
  sous licence libre ou qu'il a le droit d'utiliser, jamais inventée, ou il envoie son propre fichier.
- Le rappel de photo manquante est retiré s'il ne sert plus.
- Aucun outil ni champ n'est retiré, et les photos existantes ne changent pas.

**Ce qui reste**

- #405 règle la consigne (1) et réduit le risque sur les droits (3). La source (2) demeure : le serveur télécharge encore
  une image tierce quand l'utilisateur en veut une. Le déclarer dans le formulaire (§ 6.3).
- Si `contentUrl` est refusé, le retirer. Il n'y aurait alors sans doute plus de photos depuis une conversation Claude,
  faute de pouvoir envoyer le fichier (§ 2).

Les [transferts de fichiers](https://claude.com/docs/connectors/building/files.md) de Claude vers un connecteur
régleraient l'envoi, mais ils sont expérimentaux, réservés aux fiches de l'annuaire et demandent d'approuver nos hôtes.
Écartés pour le premier dépôt.

Effet visible : moins de plats illustrés d'office.

De même, « appelez recipe_favorites_list avant de proposer une recette » reste dans notre propre serveur et sert la
demande : acceptable. [Déduit]

## 4. Adresse du serveur

Aujourd'hui : `https://wqqnehsbepwpsjfvdpuh.supabase.co/functions/v1/menus-mcp`.

**Exigé ou conseillé ?** Conseillé : « The MCP server domain *should* match your service », et aucune preuve de domaine
n'est demandée. [Doc] La politique veut que l'on possède *ou contrôle* l'adresse : nous contrôlons ce projet Supabase.
[Déduit] Un refus reste possible ; on peut alors corriger et redéposer. [Doc]

**Peut-on la changer après le dépôt ?** Oui, mais pas seul : l'adresse n'est pas dans les champs modifiables de la
fiche, et les « autres modifications » passent par `mcp-review@anthropic.com`. Un changement d'adresse doit être
signalé. Le lien de la fiche, lui, ne change jamais. [Doc]

**Que deviennent les connexions existantes ?** [Doc]

- Elles gardent l'ancienne adresse et continuent de marcher, tant que nous la servons.
- Elles s'affichent comme « personnalisées », et la fiche comme non installée.
- Pour passer à la nouvelle, il faut retirer le connecteur, l'ajouter de nouveau et redonner son accord.

Et si l'adresse ne change pas ? Un connecteur déjà ajouté par adresse continue de marcher, mais il n'est sans doute pas
rattaché à la fiche : « Adding your server by URL doesn't link the connector to your listing », dit la page sur les
transferts de fichiers. À vérifier après publication.

| Option | Pour | Contre |
| --- | --- | --- |
| **A. Garder `supabase.co`** | Rien à faire ni à payer ; connexions actuelles inchangées | Adresse opaque ; risque de remarque à l'examen |
| B. Domaine propre Supabase, par exemple `api.parcourses.hadrien.eu` | Adresse au nom du service ; l'ancienne continue de marcher [Doc Supabase] | Option payante, sur une offre payante ; un seul domaine par projet ; code à changer |
| C. Relais sur notre domaine (Worker, par exemple) | Adresse au nom du service, sans l'option Supabase | Un prestataire de plus voit passer les jetons et les menus : politique de confidentialité à compléter ; même code à changer |

B et C demandent un changement de code : `menus-mcp` construit `resource` depuis `SUPABASE_URL`, alors que Claude exige
l'adresse saisie. Il faudrait la déduire de l'hôte appelé, parmi une liste fermée, et garder l'émetteur `supabase.co`
comme serveur d'autorisation : selon Supabase, il ne change pas avec un domaine propre. Une redirection ne suffit pas,
Claude y perd l'en-tête `Authorization`. [Doc]

**Décidé : A.** Le lien de la fiche survivrait à un changement, et les connexions aussi. Passer à B si Anthropic
le demande, ou avant de viser « Verified ».

## 5. Comment l'examinateur teste

**Ce qui bloque aujourd'hui.** Se connecter demande un compte Parcourses, puis un accord dans l'app ou un code reçu par
e-mail. L'app n'est distribuée qu'en France, l'examinateur ne pourra sans doute pas l'installer. [Déduit] La page
`/oauth/` ne crée pas de compte, et elle n'a pas de code fixe.

**Quand sert-il ?** Pas pour une fiche « Community ». Pour un examen « Verified », un examinateur demande l'accès **par
e-mail** ; ne jamais mettre d'identifiants dans le formulaire. [Doc]

**Voie retenue : un compte dédié et un jeton personnel.** Aucun développement.

1. L'éditeur crée dans l'app un compte ordinaire, avec une adresse à lui réservée à cet usage.
2. Il y crée le calendrier « Menus de démonstration », le fait remplir par Claude (une semaine de dîners) et met deux
   recettes en favori, pour que les dix outils aient de quoi répondre.
3. **À la demande de l'examinateur seulement**, il crée un jeton : « Compte », « Connexion agents », Claude, « Utiliser
   un jeton à la place », 30 jours, écriture autorisée.
4. Il répond à l'e-mail avec le jeton et ces étapes :

   > Add a custom connector in Claude with the server URL. Choose "API key", paste the token, and send it as
   > "Authorization: Bearer". No app or email code is needed. The account holds sample data only: you can create, edit
   > and delete meals freely. The token expires in 30 days.

5. Il révoque le jeton après l'examen.

Limites :

- **l'envoi de photo** : l'examinateur l'essaie avec MCP Inspector et le même jeton. Joindre ces étapes à l'e-mail :
  1. appeler `image_upload_create` avec `content_type` et `bytes`, la taille exacte du fichier ;
  2. dans les 10 minutes, envoyer le fichier avec le même type :
     `curl -X PUT -H "Content-Type: image/jpeg" --data-binary @photo.jpg "<upload_url>"` ;
  3. appeler `image_upload_complete` ;
- **la page d'accord OAuth** n'est pas testée : la montrer par une courte vidéo faite avec le compte dédié.

**Si l'examinateur exige OAuth** : la page `/oauth/` pourrait accepter un code fixe pour un compte de test, comme les
apps le font avec la fonction `review-sign-in`. Il faut modifier le site et autoriser cette fonction depuis un
navigateur (elle n'envoie aujourd'hui aucun en-tête CORS). À concevoir et à relire côté sécurité, seulement si on le
demande.

**Le compte de démonstration des stores conviendrait-il ?** En partie, et nous le déconseillons. Ses identifiants n'ont
pas été consultés.

- Pour : quatre recettes et un calendrier modifiable.
- Contre : son code fixe ne marche que dans l'app ; chaque remise à zéro, à faire avant une soumission aux stores,
  efface les droits des agents, donc couperait l'examinateur ; il ne contient pas de favori ; Apple, Google et Anthropic
  écriraient dans les mêmes données.

## 6. Contenu du dossier

### 6.1 Fiche

| Champ | Valeur |
| --- | --- |
| Nom (100 max.) | Parcourses |
| Slug, **définitif** | `parcourses` (décidé) |
| Accroche (200 max.) | Demandez vos repas de la semaine à Claude : il les pose dans vos menus Parcourses, et l'app en tire votre liste de courses. |
| Catégories (1 à 5) | La liste n'est pas publiée : choisir au dépôt la plus proche de « cuisine », « maison » ou « vie quotidienne ». Une seule suffit |
| Documentation | `https://parcourses.hadrien.eu/aide/claude/` (à publier par #406) |
| Confidentialité | <https://parcourses.hadrien.eu/confidentialite/> |
| Assistance | `parcourses@hadrien.eu` |
| Icône | `AppIcon.png`, 1024 × 1024 |

Description (2 000 max.) :

<!-- description:debut -->
```text
Parcourses est une app de menus et de listes de courses, pour iPhone et Android. Ce connecteur permet à Claude de lire et de remplir vos calendriers de menus.

Ce que Claude peut faire :
- lire les repas d'une période et leurs recettes ;
- ajouter un plat, avec ses ingrédients, ses étapes, ses temps et son nombre de parts ;
- modifier, déplacer ou supprimer un plat ;
- s'appuyer sur vos recettes favorites, en lecture seule.

Vous retrouvez les repas dans l'onglet Menus. L'app en tire une liste de courses, rangée dans l'ordre des rayons de votre magasin.

Vous gardez la main : vous choisissez les calendriers ouverts à Claude, en lecture seule ou en écriture, et vous retirez cet accès quand vous voulez dans l'app. Un assistant connecté peut lire toutes vos recettes favorites. Il n'a accès ni à vos listes de courses, ni à vos visites en magasin.

Il vous faut l'app Parcourses, disponible en France, et un compte avec une adresse e-mail.

In English: Parcourses is a French meal planning and grocery list app. This connector lets Claude read and fill the meal calendars you choose, and read your favorite recipes. The app then turns planned meals into a grocery list. It requires the Parcourses app (available in France, in French) and an account with an email address.
```
<!-- description:fin -->

### 6.2 Cas d'usage

Réponses en anglais, langue du formulaire ; les demandes restent en français, langue des utilisateurs.

1. **Plan a week of dinners.** « Prépare cinq dîners à partir de demain et ajoute-les à mon calendrier Parcourses. »
2. **Adapt a planned meal.** « Remplace le plat de jeudi par une recette végétarienne prête en 30 minutes. »
3. **Reuse favorites.** « Propose trois repas pour ce week-end à partir de mes recettes favorites. »
4. **Read the plan.** « Qu'est-ce qu'on mange cette semaine, et que faut-il préparer la veille ? »

- **Prerequisites**: the Parcourses app (iOS or Android, available in France), an account with an email address, and at
  least one meal calendar. Works on every Claude plan. On Team and Enterprise, an owner adds the connector first.
- **Reads or writes**: both. Access is read-only unless the user allows writing for a given calendar.

### 6.3 Réponses au formulaire

| Étape | Réponse |
| --- | --- |
| 1. Connection | Adresse du § 4, la même pour tous (« Universal URL ») |
| 2. Tools | Lus automatiquement : dix outils, cinq en lecture et cinq en écriture. Aucun ne doit être signalé |
| 3. Listing, 4. Use cases | § 6.1 et § 6.2 |
| 5. Company | Éditeur à titre personnel, comme dans la politique de confidentialité ; site <https://parcourses.hadrien.eu>. Contact principal : une adresse lue tous les jours, à saisir par l'éditeur |
| 6. Authentication | Connexion toujours requise ; OAuth avec enregistrement automatique (DCR) ; pas d'identifiants confiés à Anthropic |
| 7. Data handling | API : la nôtre. Données de santé : non. Contenu sponsorisé : non |
| 8. Test & launch | À attester **après** l'essai du § 7 |
| 9. Compliance | Tableau suivant |

À signaler si un champ libre le permet : « Recipe photos are optional. When a photo URL is supplied, our server downloads
the image once, strips its metadata and stores a private resized copy. »

| Attestation | Peut-on la donner ? |
| --- | --- |
| Règles de l'annuaire | Oui, une fois #405 déployé |
| API dont nous sommes l'éditeur | Oui. Le téléchargement de photos tierces est à déclarer |
| Transactions financières | Oui, aucune |
| Médias créés par IA | Oui, aucun n'est créé par le serveur |
| Injection de consignes | Oui, une fois #405 déployé |
| Collecte de la conversation | Oui, seuls les arguments des outils sont reçus |
| Documentation publique | **Pas encore** : une fois #406 en ligne |

### 6.4 Page d'aide, réalisée dans #406

`site/**` n'est pas modifié ici : le fusionner publie le site. Page `site/aide/claude/index.html`, dans la mise en page de
`confidentialite/`, liée depuis l'accueil et le pied de page. Elle recoupe #171. Contenu
proposé, avec un résumé en anglais :

1. **À quoi ça sert** : les deux premiers paragraphes de la description.
2. **Avant de commencer** : l'app, un compte avec une adresse e-mail, un calendrier (la page d'accord sait créer le
   premier).
3. **Connecter Claude** : le pas à pas de l'app (`AgentGuide`) et la vidéo `aide/agents/claude.mp4`.
4. **Claude Team et Enterprise** : au départ, le texte actuel des apps (un propriétaire ajoute le connecteur, puis chacun
   se connecte). Les textes du § 8 le remplacent après la publication de la fiche, pas avant.
5. **Exemples de demandes** : § 6.2.
6. **Ce que Claude peut lire et modifier**, avec un lien vers la politique de confidentialité.
7. **Dépannage** :
   - « Claude ne voit pas Parcourses » : « + », « Connecteurs », puis activer Parcourses ;
   - « Claude lit mais n'ajoute rien » : l'écriture n'est pas autorisée pour ce calendrier ;
   - « Un calendrier manque » : reconnecter Parcourses et le cocher ;
   - « La demande n'est plus valable » : relancer la connexion depuis Claude ;
   - « Parts à préciser » : dire à Claude pour combien de personnes.
8. **Retirer l'accès** : « Compte », « Connexion agents », « Révoquer ».
9. **Contact**, et signalement d'une faille : `parcourses@hadrien.eu`.

Captures pour cette page, facultatives, à faire avec le compte dédié du § 5 et **sans adresse e-mail visible** : l'accord
dans l'app, une conversation où Claude ajoute un plat, la semaine remplie, la page « Connexion agents ».

## 7. Étapes du dépôt

**Avant, côté projet**

1. Fusionner cette PR et #405, puis déployer `menus-mcp` une fois les deux en place.
2. Publier la page d'aide (#406).
3. Vérifier en ligne que `/aide/claude/` répond et que les consignes du serveur ne poussent plus à chercher une photo.

**Ensuite, par l'éditeur lui-même**

4. Lire les [conditions](https://support.claude.com/en/articles/13145338-anthropic-software-directory-terms) et la
   [politique](https://support.claude.com/en/articles/13145358-anthropic-software-directory-policy) de l'annuaire.
5. Préparer le compte dédié (§ 5). Le jeton de l'examinateur ne se crée qu'à sa demande.
6. Avec ce compte, ajouter Parcourses à Claude comme connecteur personnalisé et **appeler chaque outil** : lister, lire
   une période, lire une recette, lire les favoris et un favori, ajouter, modifier, supprimer. Essayer aussi l'envoi de
   photo ; s'il échoue, faire ces deux outils avec MCP Inspector et `curl` (§ 5), ce que le formulaire accepte. Créer pour
   cela un jeton de 30 jours et le révoquer aussitôt après.
7. Ouvrir <https://claude.ai/directory/manage> depuis son compte Claude personnel payant, **Submit new**, **MCP
   connector**, et recopier le § 6. La saisie est gardée dans le navigateur.
8. Relire surtout le **slug** et le nom, cocher les sept attestations, puis envoyer.
9. Suivre l'état : **In review**, puis **Approved**, ou **Changes requested** ou **Not approved** avec un
   commentaire : on corrige et on redépose. Aucun délai n'est annoncé.
10. Une fois **Approved**, toucher **Publish** : rien n'est en ligne avant. Modifier la fiche avant de publier relance un
    examen.

**Après**

11. Vérifier le lien `https://claude.ai/directory/connectors/parcourses`, puis lancer le § 8.
12. Tout changement important (outils, données, adresse) doit être signalé. Les noms d'outils de la fiche se modifient
    dans le portail. Retrait : `mcp-review@anthropic.com`.

## 8. Bouton « Ajouter à Claude », après publication

Conception seule. À ne coder qu'une fois la fiche en ligne.

### Essais préalables

Ouvrir le lien de la fiche, avec et sans l'app Claude installée, et noter ce qui s'affiche :

| | Compte personnel | Team, membre | Team, propriétaire |
| --- | --- | --- | --- |
| iPhone, navigateur intégré | | | |
| Android, navigateur | | | |
| Ordinateur | | | |

L'ancien lien n'est pas à réessayer sur Android : il fonctionne avec un compte personnel et échoue avec un compte Team,
sur le même téléphone (§ 2). L'essai utile est celui de la fiche avec un compte Team.

### Lien

- `AgentConnection.claudeListingURL` : adresse de la fiche, constante, même nom sur iOS et Android.
- `claudeURL(endpoint)` ne change pas. Il reste nécessaire dans deux cas : **le jeton** (« API key » ne se choisit que
  dans la fenêtre d'un connecteur personnalisé) et **un serveur local ou de test**, que la fiche ne désigne pas.
- Règle : « Ajouter à Claude » ouvre la fiche si l'adresse du serveur est celle de production, sinon `claudeURL`. Un
  vecteur commun la vérifie dans `shared/test-vectors/agent-connection/`, avec sa référence.

| Endroit | Changement |
| --- | --- |
| iOS `AgentsView.swift` (écran Claude) | Bouton et partage vers la fiche ; navigateur intégré conservé, l'approbation s'affiche par-dessus |
| Android `AgentStepsScreen.kt` | Idem ; garder l'ouverture forcée dans le navigateur, sauf si les essais montrent que l'app Claude ouvre bien la fiche |
| iOS `AgentsView.swift`, Android `AgentTokenDetail.kt` (jeton créé) | Inchangés : lien personnalisé |
| `AgentGuide` des deux apps | Étapes 2 et 3 remplacées par « La fiche de Parcourses s'ouvre. Touchez « Connecter ». » (libellé exact à relever) |
| `shared/test-vectors/agent-guide/guides.json` | Mêmes textes que `AgentGuide`, à changer ensemble |
| Sous-titre de Claude, `AgentConnection.swift` et `AgentConnection.kt` | « Lien vers claude.ai, déjà rempli » devient « Fiche de Parcourses dans Claude », y compris dans `ios/ParcoursesUITests/TextGrowth.swift` |
| Vidéo `claude.mp4` | À refaire, elle montre l'ancienne fenêtre |
| Site | Aucun bouton aujourd'hui : en ajouter un sur l'accueil et sur la page d'aide |
| `SYNC.md` | Une ligne |

Les anciennes versions des apps gardent l'ancien lien, qui continue de marcher. Une personne déjà connectée n'a rien à
refaire : ne pas l'inviter à se reconnecter.

### Textes

La documentation nomme le bouton de Claude « Connect to Claude » ou « Add », et « Connect for your team » pour un
propriétaire. Relever les libellés français pendant les essais avant de figer « Connecter » ci-dessous.

L'app ne peut pas connaître l'offre Claude de la personne : le message est toujours visible, sous le bouton.

| Endroit | Texte |
| --- | --- |
| Premier paragraphe | Ouvre la fiche de Parcourses dans Claude. Touchez « Connecter », puis choisissez vos calendriers. |
| Bouton | Ajouter à Claude |
| Partage | Envoyer le lien vers mon ordinateur |
| Sous le bouton | **Claude Team ou Enterprise** : un propriétaire de l'organisation doit d'abord ajouter Parcourses. Si Claude vous propose de le demander, faites-le, ou envoyez-lui le lien. Une fois Parcourses ajouté, revenez ici pour vous connecter. |
| Second partage | Envoyer le lien à un propriétaire |
| Message partagé | Bonjour, peux-tu ajouter le connecteur Parcourses à notre organisation Claude ? Voici sa fiche : {lien}. Chacun se connecte ensuite avec son propre compte. |
| Page d'aide, pour un propriétaire | Choisissez « Connect for your team » pour toute l'organisation, ou « Connect just for me » pour essayer seul. |

La note « Claude gratuit : un seul connecteur personnalisé à la fois » disparaît si l'essai confirme qu'un connecteur de
l'annuaire n'entre pas dans cette limite ; la documentation ne le dit pas.

**En attendant la fiche**, le texte actuel des apps est juste : il dit déjà de passer par un propriétaire. Un
avertissement plus visible fait l'objet de #407.

## 9. Décisions

Prises par l'éditeur le 30 décembre 2026. Aucune question produit ne reste ouverte.

1. **Photos (§ 3)** : facultatives pour tous les agents, dans #405. `contentUrl` est gardé, et déclaré au dépôt.
2. **Adresse (§ 4)** : `supabase.co` est gardée. En changer seulement si Anthropic le demande.
3. **Examinateur (§ 5)** : un compte dédié et un jeton de 30 jours, pas le compte des stores.
4. **Langue** : fiche en français, avec un résumé en anglais.
5. **Dépôt** : par l'éditeur, depuis son compte Claude personnel payant.
6. **Slug** : `parcourses`, définitif. La marque n'est pas encore déposée (#3).
7. **Page d'aide** : `https://parcourses.hadrien.eu/aide/claude/`, dans #406.

## 10. Sources

Lues le 30 décembre 2026.

- [Publier dans l'annuaire](https://claude.com/docs/directory/publish.md),
  [déposer un connecteur](https://claude.com/docs/connectors/building/submission.md),
  [liste de contrôle](https://claude.com/docs/connectors/building/review-criteria.md),
  [suivi du dépôt](https://claude.com/docs/directory/submission-status.md)
- [Authentification](https://claude.com/docs/connectors/building/authentication.md),
  [essais et compte de test](https://claude.com/docs/connectors/building/testing.md),
  [dépannage](https://claude.com/docs/connectors/building/troubleshooting.md),
  [limites du serveur](https://claude.com/docs/connectors/building/index.md)
- [Gérer la fiche](https://claude.com/docs/connectors/building/managing-your-listing.md),
  [après la publication](https://claude.com/docs/connectors/building/after-publishing.md),
  [labels](https://claude.com/docs/connectors/verification.md)
- [Annuaire, demandes Team et changement d'adresse](https://claude.com/docs/connectors/directory.md),
  [annuaire ou connecteur personnalisé](https://claude.com/docs/connectors/building/directory-vs-custom.md),
  [ajout par adresse](https://claude.com/docs/connectors/custom/add-unlisted.md),
  [premiers pas](https://claude.com/docs/connectors/getting-started.md)
- [Conditions](https://support.claude.com/en/articles/13145338-anthropic-software-directory-terms) et
  [politique](https://support.claude.com/en/articles/13145358-anthropic-software-directory-policy) de l'annuaire
- Supabase : [domaines propres](https://supabase.com/docs/guides/platform/custom-domains),
  [serveur MCP et domaine propre](https://supabase.com/docs/guides/ai-tools/byo-mcp),
  [serveur OAuth](https://supabase.com/docs/guides/auth/oauth-server/getting-started)
