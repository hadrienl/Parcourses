# #158 : connecter un agent IA à Parcourses plus simplement

> Étude, **non validée**. Base de lecture : `main` (7e5ad81), PR #168 (ouverte) pour le correctif de la page `/oauth/`.
> Documentation des clients et de Supabase relue le 2026-12-07 (sources au §11). Aucune ligne de code d'application.

## 1. La question

« Existe-t-il une manière plus simple de connecter un agent IA à l'API Parcourses que le parcours actuel ? »

Réponse courte : **oui, pour Claude et Codex ; en partie pour ChatGPT**. Trois leviers, cumulables :

1. **ne plus taper l'URL** : l'app ouvre un lien qui pré-remplit le connecteur dans Claude, ou donne la commande Codex
   à copier ; plus tard, la fiche d'annuaire remplace le lien ;
2. **ne plus attendre un code e-mail** : la page de consentement se valide depuis l'app Parcourses, déjà connectée
   (QR code ou code court) ;
3. **ne plus dépendre du retour OAuth** pour Codex : un jeton personnel créé dans l'app.

Le flux « device authorization » (RFC 8628) est impossible aujourd'hui : aucun client ni Supabase ne le proposent.

**Un simple lien qui ajoute le serveur** (§9) : il existe pour **Claude sur le web** (lien pré-rempli documenté),
**pas pour ChatGPT** (ajout manuel sur le web, réservé à Pro en lecture seule, Business et Enterprise ; ailleurs,
seule une fiche d'annuaire ouvrira l'accès). D'où un lot 0 : un guide de connexion avec vidéos courtes (§10).

## 2. Parcours actuel

Exemple Claude web, première connexion :

| # | Où | Action |
| --- | --- | --- |
| 1 | Claude | Réglages → Connecteurs → « Ajouter un connecteur personnalisé » |
| 2 | Claude | Trouver puis coller l'URL `https://wqqnehsbepwpsjfvdpuh.supabase.co/functions/v1/menus-mcp` |
| 3 | Claude | « Ajouter », puis « Connecter » : la page `/oauth/` s'ouvre |
| 4 | Page | Saisir son adresse e-mail, « Recevoir un code » |
| 5 | Messagerie | Ouvrir l'e-mail, copier le code |
| 6 | Page | Coller le code, « Se connecter » |
| 7 | Page | Cocher les calendriers, choisir lecture ou modification, « Autoriser » |
| 8 | Claude | Retour automatique, connecteur actif |

Huit étapes, deux changements d'application, une URL technique à recopier. La PR #168 évite les étapes 4 à 6
lors d'une nouvelle tentative dans les 30 minutes, mais pas la première fois.

Points de friction mesurés :

- **l'URL** n'est écrite nulle part dans l'app ; c'est une adresse `supabase.co` opaque ;
- **le code e-mail** est l'étape la plus longue et celle qui fait déborder Codex (300 s, PR #168) ;
- **le retour** dépend du client : HTTPS côté serveur pour Claude et ChatGPT (fiable), récepteur `127.0.0.1`
  temporaire pour Codex (fragile).

## 3. Ce que chaque client accepte réellement

| Client | Ajout d'un serveur MCP par URL | Authentification acceptée | Retour OAuth | Enregistrement du client |
| --- | --- | --- | --- | --- |
| **Claude web / Desktop** | Tous les plans (Free : un seul connecteur personnalisé). Team/Enterprise : ajouté par un propriétaire, chaque membre se connecte. | OAuth, **clé d'API** (`Authorization: Bearer`, sans préfixe ou en-tête dédié), ou sans authentification | `https://claude.ai/api/mcp/auth_callback`, fixe, côté serveur | CIMD (préféré), DCR, ou client fourni à la main |
| **Claude iOS / Android** | Pas documenté pour un connecteur personnalisé ; l'installation depuis l'annuaire est en bêta. Les connecteurs ajoutés sur le web apparaissent sur mobile. | idem | même URL HTTPS : **fonctionne depuis le mobile** | idem |
| **ChatGPT web** | **Business, Enterprise/Edu** seulement, via Plugins → « Add custom MCP server ». Pro : lecture seule. Plus/Free/Go : non documenté, donc pas d'accès par URL. | OAuth ou sans authentification. **Pas de clé d'API ni de jeton fixe.** | `https://chatgpt.com/connector_platform_oauth_redirect` si le serveur annonce l'identification de l'émetteur (`iss`), sinon `https://chatgpt.com/connector/oauth/{id}` | client fourni, CIMD ou DCR |
| **ChatGPT iOS / Android** | **Non** (« web only »). Utilisation sur mobile d'un serveur ajouté sur le web : non documentée. | — | — | — |
| **ChatGPT « Dots »** | Branche les « plugins » installés ; ordinateur et navigateur **dans le nuage**. Serveurs MCP personnalisés et OAuth non documentés. | — | — | — |
| **Codex CLI, app Mac, extension IDE** (configuration partagée `~/.codex/config.toml`) | `codex mcp add parcourses --url …` | OAuth, ou **jeton fixe** (`bearer_token_env_var`, `http_headers`, `env_http_headers`) | récepteur `http://127.0.0.1:<port>/callback/<id>`, **300 s fixes** (`DEFAULT_OAUTH_TIMEOUT_SECS`) en CLI ; l'app passe par un protocole qui accepte un `timeoutSecs` | client configuré, puis CIMD, puis DCR |
| **Codex cloud** | Pas de doc officielle sur les serveurs MCP distants avec OAuth ; deux tickets ouverts (#57061, #8835) confirment l'échec du retour `localhost` à distance. | — | — | — |

Conséquences pour Parcourses :

- **Supabase Auth ne propose pas CIMD** : Claude, ChatGPT et Codex retombent sur DCR, ce qui marche. Chaque
  connexion crée un nouveau client OAuth, d'où plusieurs lignes « Claude » dans « Agents autorisés » au fil des essais.
- **Supabase ne renvoie pas `iss`** : Codex ajoute `/callback/<id>` à son retour et ChatGPT utilise son URL par
  connecteur. Avec DCR, c'est transparent.
- **Le jeton fixe est accepté par Claude et Codex, refusé par ChatGPT.**
- **Pour un utilisateur ChatGPT grand public (Plus), seule une fiche dans l'annuaire de plugins rend la connexion
  possible.** Ajouter l'URL à la main lui est fermé, quoi que fasse Parcourses.
- Le cas « Dots » observé dans la PR #168 (navigateur dans une VM, retour `127.0.0.1` vers une autre machine) est
  structurellement sans issue avec OAuth (RFC 8252) : la page ne peut pas joindre le récepteur. Rien côté Parcourses
  ne le corrige, hormis un jeton fixe si l'environnement de Dots permet de le configurer, ce qui n'est pas documenté.

## 4. Options

Notation des coûts : S (≤ 1 jour), M (2–4 jours), L (≥ 1 semaine), sur les deux plateformes quand une app est concernée.

### A. Raccourcir le parcours sans changer d'architecture

| Mesure | Effet | Faisabilité Supabase | Coût |
| --- | --- | --- | --- |
| A1. Session reprise 30 min (PR #168) | Étapes 4–6 supprimées lors d'une nouvelle tentative | Faite | — |
| A2. Consentement en un écran : client, hôte de retour, calendriers et droits sur une seule vue, bouton principal en bas, **pré-cocher le calendrier s'il n'y en a qu'un** | −1 action la plupart du temps | Page seule | S |
| A3. Lien magique au lieu du code | Un clic au lieu d'un copier-coller, **sur le même appareil seulement** ; ouvre souvent un autre onglet ou navigateur que celui du client | `signInWithOtp` + modèle d'e-mail | S |
| A4. Passkey | Connexion d'un geste, sans e-mail | **Bêta expérimentale** (mai 2026), origines HTTPS ; il faut d'abord enregistrer une passkey, donc un nouvel écran dans les deux apps et le domaine `webcredentials` | M–L, risque bêta |
| A5. Sign in with Apple / Google sur la page | Un geste si l'identité est liée | Les comptes Parcourses sont **e-mail ou anonymes** ; Apple masque souvent l'adresse, la liaison au compte existant n'est pas garantie et créerait des doublons | M, risque produit |

Parcours obtenu (A1+A2, première fois) : 7 étapes, toujours un passage par la messagerie. Clients : tous ceux qui
font l'OAuth aujourd'hui. Sécurité inchangée. **Gain modeste ; A2 vaut d'être fait, A3–A5 non.**

### B. Valider le consentement depuis l'app Parcourses (recommandé)

Le client OAuth reste inchangé ; c'est la **page `/oauth/` qui change de moyen d'identification**. Au lieu de
demander un code e-mail, elle propose :

- **sur un ordinateur** : un **QR code** à scanner avec le téléphone ;
- **sur le téléphone lui-même** : un bouton « Ouvrir dans Parcourses » ;
- **dans tous les cas** : un **code court** (ex. `K7P-42Q`) à saisir dans l'app, pour une caméra indisponible ou un
  navigateur distant ;
- en secours, le code e-mail actuel.

Côté app, « Menus → Agents autorisés → Approuver une connexion » ouvre l'écran natif de consentement (nom du client,
hôte de retour, calendriers, droits) avec la session déjà ouverte. Après « Autoriser », **la page web se redirige
seule** vers le client : l'utilisateur n'a rien à recopier dans le sens retour.

```text
Page /oauth/ (ordinateur)          Edge Function oauth-pairing          App Parcourses (téléphone)
  génère secret S, affiche
  QR(authorization_id, S) ───────────────────────────────────────────▶ scan / lien / code court
                                                                       GET  /oauth/authorizations/{id}  (session app)
                                                                       écran natif, calendriers
                                                                       agent_grant + POST …/consent → redirect_url
                                      ◀── dépose redirect_url sous hash(S)
  interroge toutes les 2 s ─────────▶ rend redirect_url une fois, efface
  location.assign(redirect_url)
```

Parcours (Claude web) : 1. ajouter le connecteur, 2. « Connecter », 3. scanner le QR, 4. « Autoriser » dans l'app,
5. retour automatique. **5 étapes au lieu de 8, sans messagerie**, typiquement 20 à 40 s : Codex reste très en deçà
des 300 s.

- **Clients couverts** : tous ceux qui passent par OAuth (Claude toutes surfaces, ChatGPT, Codex CLI et app), puisque
  rien ne change côté client. Le cas Dots reste bloqué par le retour `127.0.0.1` (§3), même si l'approbation, elle,
  réussirait.
- **Faisabilité Supabase** : les routes `GET /oauth/authorizations/{id}` et `POST …/consent` exigent une session
  utilisateur, **celle de l'app convient** (comptes e-mail ; un compte anonyme n'a de toute façon pas de calendrier
  partagé). Le `redirect_url` renvoyé contient le code d'autorisation, à usage unique, lié au PKCE du client et valable
  10 min. À construire : une table `menus.oauth_pairings` (hash du secret, hash du code court, `authorization_id`,
  `redirect_url`, expiration 5 min, tentatives) et une Edge Function anonyme limitée en débit qui ne rend le
  `redirect_url` qu'au détenteur du secret. Aucun changement de configuration Auth.
- **Lien vers l'app** : les liens universels de `parcourses.hadrien.eu` ne couvrent que `/i/`. Un lien universel suivi
  depuis une page **du même domaine** reste dans Safari ; il faut donc soit un sous-domaine, soit le schéma
  `parcourses://` déjà déclaré. Comportement dans la fenêtre d'authentification intégrée des clients mobiles
  (`ASWebAuthenticationSession`, Custom Tabs) **à prototyper** ; le code court reste l'issue garantie.
- **Sécurité** :
  - la session de l'utilisateur ne quitte jamais l'app ; le navigateur ne reçoit ni jeton ni session, seulement
    l'URL de retour, qu'il aurait reçue de toute façon ;
  - risque propre aux flux inter-appareils : **hameçonnage du consentement** (on fait scanner à la victime le QR d'une
    demande lancée par l'attaquant). Parades : l'app affiche le nom du client **et l'hôte de retour** (`127.0.0.1`
    signale une connexion locale), refuse une demande de plus de 5 minutes, demande de confirmer « Ce code est affiché
    sur votre écran en ce moment », calendriers jamais cochés d'office pour un client inconnu ; droits limités aux
    calendriers choisis et révocables. Le parcours e-mail actuel n'est pas plus sûr : l'attaquant peut aussi faire
    saisir un code e-mail sur sa page ;
  - code court : 8 caractères sans ambiguïté, 5 min, 5 essais, lié au secret de la page.
- **Coût** : **M–L**. Page web (S), table + fonction + tests (M), écran natif iOS et Android avec scan QR et saisie
  de code (M), liens et associations de domaine (S). Les deux apps suivent les mêmes noms (`SYNC.md`).

### C. Device authorization (RFC 8628)

Le client afficherait un code à saisir sur `parcourses…/device`, puis interrogerait le serveur. **Impossible** :
la spécification MCP 2025-11-25 ne décrit que le code d'autorisation ; Claude, ChatGPT et Codex n'implémentent pas le
flux « device » pour MCP (Codex ne l'a que pour sa propre connexion ChatGPT) ; Supabase Auth n'accepte que
`authorization_code` et `refresh_token`. L'option B reprend l'ergonomie (un code court) sans exiger le support du
client. **Écartée.**

### D. Jeton d'accès personnel créé dans l'app

« Agents autorisés → Créer un jeton » : choix des calendriers et des droits, durée, puis le jeton s'affiche **une
seule fois** (préfixe reconnaissable, ex. `pcs_…`).

- **Parcours Codex** : 1. créer le jeton dans l'app, 2. copier la commande proposée par l'app
  (`codex mcp add parcourses --url … --bearer-token-env-var PARCOURSES_TOKEN`) et la variable, 3. c'est tout :
  **aucun navigateur, aucun délai de 300 s**, fonctionne aussi sur une machine distante (devbox, et peut-être Dots).
- **Parcours Claude** : 1. créer le jeton, 2. ouvrir le lien pré-rempli (option E), choisir « API key », coller,
  3. « Ajouter ». Trois étapes, sans page de consentement.
- **ChatGPT : non couvert** (pas de jeton fixe).
- **Faisabilité** : Supabase n'a pas de jeton personnel par utilisateur ; à construire. Table `menus.agent_tokens`
  (hash SHA-256 seulement, préfixe, calendriers, droits, expiration, dernière utilisation, révocation). `menus-mcp`
  reconnaît le préfixe et appelle une RPC dédiée qui vérifie le hash et applique **la même règle d'intersection**
  que pour un client OAuth (le jeton devient un « client » `pat:<id>` dans `menus.agent_grants`). Les droits restent
  revérifiés à chaque appel.
- **Sécurité** : secret de longue durée **en clair chez l'utilisateur** (fichier de configuration, historique du
  shell, presse-papiers) ; pas de rotation automatique ; sur Claude Team/Enterprise la clé est **partagée par toute
  l'organisation**, il faut donc l'interdire dans l'aide. Parades : durée par défaut 90 jours, révocation immédiate
  depuis l'app, « utilisé pour la dernière fois », préfixe détectable par les scanners de secrets, droits limités aux
  calendriers choisis, jamais de jeton dans les journaux.
- **Coût** : **M** (RPC, table, branche de `menus-mcp`, tests SQL ; écran de création et liste dans les deux apps).

### E. Ne plus taper l'URL : lien pré-rempli et annuaires

**E1. Lien et commande générés par l'app** (« Connecter un agent » dans « Agents autorisés ») :

- Claude : l'app ouvre
  `https://claude.ai/customize/connectors?modal=add-custom-connector&connectorName=Parcourses&connectorUrl=<URL encodée>`
  (lien documenté par Anthropic) ; l'utilisateur confirme. Fonctionnement dans l'app Claude mobile non documenté :
  sur téléphone, l'app propose aussi « Envoyer le lien vers mon ordinateur » (feuille de partage).
- Codex : la commande à copier.
- ChatGPT Business/Enterprise : l'URL à copier et les trois écrans à suivre. ChatGPT grand public : « disponible
  après publication dans l'annuaire » (E3).

Coût **S**, aucun examen externe. Supprime l'étape 2 et la recherche de l'URL.

**E2. Annuaire de connecteurs Claude.** Fiche avec un lien permanent `claude.ai/directory/connectors/<slug>`, bouton
« Connect » sans URL, suggestions dans le produit, mobile en bêta. Exigences : OAuth, chaque outil avec un `title` et
`readOnlyHint`/`destructiveHint` (**les `title` manquent aujourd'hui** ; `idempotentHint: true` sur
`calendar_entry_create` est discutable), pages de documentation et de confidentialité, attestations de conformité,
analyse automatique puis classement « Community ». Coût **S–M** plus le délai d'examen.

**E3. Annuaire de plugins ChatGPT.** **Seul moyen de toucher les utilisateurs Plus.** Exigences plus lourdes :
vérification d'identité de l'éditeur, défi de domaine `/.well-known/openai-apps-challenge` sur le domaine du serveur
(aujourd'hui `wqqnehsbepwpsjfvdpuh.supabase.co`, qu'on ne contrôle pas : il faudrait un domaine personnalisé
Supabase, option payante, ou un mandataire sur `parcourses.hadrien.eu`), **compte de test sans MFA** (l'OTP e-mail
gêne : réutiliser le mécanisme de `review-sign-in` déjà fait pour l'App Store), cas de test, vidéo, revalidation
quotidienne. Coût **M–L**, délai externe.

## 5. Synthèse

| Option | Étapes (1re fois) | Claude | ChatGPT | Codex | Supabase | Sécurité | Coût |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Actuel | 8, messagerie | oui | Business+ web | fragile (300 s) | natif | bonne | — |
| A2 consentement en un écran | 7 | oui | idem | idem | page | inchangée | S |
| A3–A5 lien magique, passkey, Apple/Google | 6–7 | oui | idem | idem | bêta ou liaison de comptes | variable | M–L |
| **B approbation dans l'app** | **5**, sans messagerie | oui | idem | **fiable** | table + fonction | bonne, hameçonnage à encadrer | M–L |
| C device flow | — | non | non | non | non supporté | — | impossible |
| **D jeton personnel** | **3** | oui (plans perso) | **non** | **excellent**, y compris à distance | à construire | secret durable | M |
| **E1 lien / commande depuis l'app** | −1 | oui | aide seulement | oui | aucun | neutre | **S** |
| E2 annuaire Claude | −1 | oui, mobile bêta | — | — | aucun | neutre | S–M + examen |
| E3 annuaire ChatGPT | −1 | — | **ouvre Plus** | — | domaine, compte de test | neutre | M–L + examen |

## 6. Recommandation et découpage en lots

Direction : **l'app Parcourses devient le point de départ et l'endroit où l'on consent**. On garde OAuth et la page
`/oauth/` comme socle commun, on retire le code e-mail du chemin principal, et on ajoute le jeton personnel pour
les clients à retour local.

| Lot | Contenu | Dépend de | Coût |
| --- | --- | --- | --- |
| **0. Guide de connexion** | Page d'aide `/agents/` (§10), vidéos courtes, lien depuis l'app et depuis `/oauth/` ; utile tout de suite, ajusté à chaque lot | — | S + enregistrements |
| **1. Connecter depuis l'app** | Écran « Connecter un agent » (Claude : lien pré-rempli ; Codex : commande ; ChatGPT : aide), consentement en un écran (A2), `title` des outils et annotations corrigées | PR #168 | S |
| **2. Approbation dans l'app** | Option B : QR, bouton « Ouvrir dans Parcourses », code court, e-mail en secours ; table de jumelage, Edge Function, écrans natifs, liens d'app ; tests SQL, Deno et de page | lot 1 | M–L |
| **3. Jeton personnel** | Option D : création, liste, révocation dans l'app ; vérification dans `menus-mcp` ; la commande Codex du lot 1 passe au jeton | lot 1 | M |
| **4. Annuaire Claude** | Fiche, documentation publique, attestations | lot 1 (annotations) | S–M + délai |
| **5. Annuaire ChatGPT** | Domaine du serveur, compte de test, dossier de soumission | lots 2 et 4 | M–L + délai |

Ordre conseillé : 0 en premier (indépendant), puis 1 → 3 → 2 → 4 → 5 si l'on vise d'abord Codex (problème le plus visible), 1 → 2 → 3 sinon.

## 7. Questions à trancher

1. **Approbation dans l'app (lot 2)** : en faire le chemin principal et garder le code e-mail en secours ?
   *Recommandé : oui.* Alternative : la proposer à côté du code e-mail, sans le mettre en avant.
2. **Jeton personnel (lot 3)** : l'accepter malgré un secret durable chez l'utilisateur ? Si oui, quelle durée par
   défaut ? *Recommandé : oui, 90 jours, présenté d'abord pour Codex, déconseillé sur Claude Team/Enterprise.*
   Alternative : ne pas le faire et compter sur le lot 2 pour tenir les 300 s de Codex.
3. **Annuaires (lots 4–5)** : publier Parcourses comme connecteur public, avec ce que cela engage (politique de
   confidentialité étendue aux agents, compte de test, examen, peut-être un domaine personnalisé payant pour
   ChatGPT) ? *Recommandé : Claude maintenant, ChatGPT plus tard.*
4. **Pré-cochage** : la validation de #158 dit « aucun calendrier n'est coché par défaut ». Pré-cocher le calendrier
   unique (en lecture seule) quand il n'y en a qu'un ? *Recommandé : oui en lecture seule ; jamais l'écriture.*
5. **Vidéos du guide (lot 0)** : les parties ChatGPT et Claude se filment avec un compte réel. Les enregistres-tu
   toi-même sur un script fourni (≈ 10 min de capture au total), ou se contente-t-on de captures d'écran annotées ?
   *Recommandé : tu enregistres ChatGPT web et Claude web, le reste est produit automatiquement (§10.3).*

## 9. Existe-t-il un lien qui ajoute le serveur d'un clic ?

Question posée après le test du correctif (PR #168) : « Est-ce qu'il existe un moyen d'ajouter le serveur MCP via un
simple lien vers GPT ? » Réponse vérifiée le **2026-12-07** dans la documentation officielle ; **rien n'a été testé
avec un compte** (la lecture de claude.ai dans la vue web attendait une autorisation restée sans réponse). Les pages
du centre d'aide OpenAI n'affichent qu'une date relative (« mise à jour il y a 3 à 5 jours »).

### 9.1 ChatGPT : non, pas pour un serveur personnalisé

- **Aucun lien pré-rempli ni bouton « Add to ChatGPT » n'est documenté** pour un serveur MCP hors annuaire. Le seul
  chemin décrit est manuel : `chatgpt.com/plugins` → « + » → « Add custom MCP server » → nom, URL, authentification →
  « Create as a plugin » ([Apps SDK, *Connect from ChatGPT*](https://developers.openai.com/apps-sdk/deploy/connect-chatgpt)).
- Le mode développeur n'est plus un préalable : « You don't need to turn on Developer Mode first »
  ([help 12584461](https://help.openai.com/en/articles/12584461)).
- **Lien de partage dans un espace de travail** : un plugin publié dans un espace Business/Enterprise peut être partagé
  par un lien `chatgpt.com/plugins/share/<id>` ; le destinataire doit encore l'installer, et un compte hors de cet
  espace n'y a pas accès ([help 20001256](https://help.openai.com/articles/20001256-plugins-in-chatgpt-and-codex),
  [notes de version, 2026-07-09](https://help.openai.com/en/articles/11391654)). Utile pour une entreprise, pas pour un
  foyer.
- **Annuaire** : « available across ChatGPT plans » sur le web et le bureau (help 20001256). Un lien permanent vers la
  fiche d'un plugin n'est pas documenté aujourd'hui.

| Offre | Web : ajout par URL | Mac / Windows | iOS / Android | Fiche d'annuaire (une fois publiée) |
| --- | --- | --- | --- | --- |
| Free, Go, Plus | **non documenté, donc non** | non documenté | **non** (« web only ») | oui, web et bureau |
| Pro | oui, **lecture seule** (« read/fetch ») : nos outils d'écriture seraient inutilisables | non documenté | non | oui |
| Business | oui, **admins et propriétaires seulement**, puis partage aux membres | non documenté | non | oui, selon la politique de l'espace |
| Enterprise / Edu | oui, si un rôle RBAC l'accorde | non documenté | non | oui, selon la politique de l'espace |

Installer ou connecter un plugin depuis l'app mobile n'est pas documenté ; on peut seulement y parcourir les plugins.

**Conclusion ChatGPT** : un « simple lien » n'existe pas pour un serveur personnalisé. Pour un abonné Plus, il n'y a
même aucun moyen manuel : seule la publication dans l'annuaire (lot 5) ouvre l'accès, et donnera alors une fiche
à « Connect ». Pour Pro, Business et Enterprise, il faut expliquer le parcours web (lot 0).

### 9.2 Claude : oui, sur le web

Le lien est documenté mot pour mot ([*Directory vs custom*](https://claude.com/docs/connectors/building/directory-vs-custom.md)) :
« Both directory and custom connectors have a URL you can share from your own documentation, a **Connect to Claude**
button, or an onboarding email. » Il ouvre la fenêtre d'ajout pré-remplie, avec un avertissement indiquant que les
valeurs viennent d'un lien externe ; l'utilisateur confirme ; un utilisateur déconnecté se connecte d'abord.

```text
https://claude.ai/customize/connectors?modal=add-custom-connector&connectorName=Parcourses&connectorUrl=https%3A%2F%2Fwqqnehsbepwpsjfvdpuh.supabase.co%2Ffunctions%2Fv1%2Fmenus-mcp
```

| Offre | Web (claude.ai) | Desktop Mac / Windows | iOS / Android |
| --- | --- | --- | --- |
| Free | oui (un seul connecteur personnalisé) | non documenté ; le lien s'ouvre dans le navigateur, où il marche | non documenté ; ajout décrit seulement sur web et bureau. Le connecteur ajouté sur le web **s'utilise** ensuite sur mobile |
| Pro, Max | oui | idem | idem |
| Team, Enterprise : propriétaire | oui, et variante d'administration `claude.ai/admin-settings/connectors?modal=add-custom-connector&…` pour toute l'organisation | idem | idem |
| Team, Enterprise : membre | **non** : « you can't add a custom connector yourself, so ask an Owner ». Effet du lien pour un membre non documenté ; une fois le connecteur ajouté par l'organisation, le membre clique « Connect » | idem | idem |

Aucun lien `claude://` ni ressource graphique officielle « Connect to Claude » n'est fourni (le seul kit de bouton
d'Anthropic concerne la facturation liée).

**Conclusion Claude** : un bouton « Ajouter à Claude » sur la page d'aide et dans l'app suffit pour les offres
individuelles sur le web ; sur téléphone, l'ouvrir dans le navigateur (claude.ai) ou l'envoyer à son ordinateur.
**À tester** sur chaque offre et sur l'app Desktop avant de l'annoncer (lot 0, étape de recette).

## 10. Lot 0 : guide de connexion

Objectif : qu'un utilisateur réussisse seul, du premier coup, sur le client qu'il a, sans lire un texte technique.
Le guide sert aussi de recette continue des parcours.

### 10.1 Contenu et emplacement

- Page `https://parcourses.hadrien.eu/agents/` (dans `site/agents/`, même règles que le reste du site : aucune
  ressource distante, CSP stricte, vérifiée par `scripts/check-site.ts`).
- Accès : « Menus → Agents autorisés → Connecter un agent » dans les deux apps (lien externe), lien depuis la page
  `/oauth/` (« Besoin d'aide ? ») et depuis l'erreur « délai dépassé » de Codex (PR #168).
- Un onglet par client, choisi d'après le navigateur quand c'est possible, sinon ChatGPT en premier :

| Client | Pas-à-pas le plus court (aujourd'hui) | Durée vidéo cible |
| --- | --- | --- |
| **Claude** (web, Desktop) | 1. bouton « Ajouter à Claude » (lien §9.2), 2. « Ajouter » puis « Connecter », 3. code e-mail sur la page Parcourses, 4. cocher le calendrier, « Autoriser ». Encart : sur mobile, ajouter depuis un ordinateur, puis l'utiliser partout ; Team/Enterprise : demander au propriétaire. | 30 s |
| **ChatGPT web** (Pro lecture seule, Business, Enterprise) | 1. ouvrir `chatgpt.com/plugins`, 2. « + » → « Add custom MCP server », 3. bouton « Copier l'adresse » de la page d'aide, coller, nom « Parcourses », authentification OAuth, 4. « Create as a plugin » puis installer, 5. code e-mail, calendrier, « Autoriser ». Encart : Plus/Free, pas encore possible ; mobile, pas possible. | 45 s |
| **Codex** (CLI, app Mac) | 1. copier `codex mcp add parcourses --url <URL>`, 2. `codex mcp login parcourses`, 3. page Parcourses en moins de 5 min. Après le lot 3 : une commande avec jeton, sans navigateur. | 20 s, terminal |

Le texte de chaque étape fait foi ; la vidéo illustre. Chaque bloc porte « Vérifié le <date> avec <client, version> ».

### 10.2 Format

- **MP4 H.264**, sans son, 1280 × 800 au plus, 30 i/s ramené à 15, **< 2 Mo par vidéo** ; image d'attente PNG ;
  balise `<video muted loop playsinline controls preload="none">`. Le GIF est écarté (5 à 10 fois plus lourd, flou).
- Sous-titres incrustés courts (« 1. Ajouter le connecteur ») et piste `.vtt` pour les lecteurs d'écran ; respect de
  `prefers-reduced-motion` (pas de lecture automatique).
- Adresse e-mail, nom et autres comptes masqués ; compte Parcourses de démonstration avec un calendrier « Semaine
  type ». Pas de logo des clients ni d'allusion à un partenariat (règles de marque OpenAI : pas d'endossement implicite,
  marques jamais plus visibles que la nôtre).
- **Hébergement** : dans le dépôt, sous `site/agents/media/`, publié par GitHub Pages comme le reste du site
  (aucune dépendance tierce, conforme à la CSP « pas de ressource distante »). Trois vidéos ≈ 6 Mo : négligeable face
  à la limite de 1 Go d'un site Pages. Git LFS est exclu : Pages ne le sert pas.

### 10.3 Ce qui se produit automatiquement, ce qui demande ton compte

| Séquence | Production | Pourquoi |
| --- | --- | --- |
| Page `/oauth/` (code, calendriers, « Autoriser ») | **Automatique** : Playwright enregistre la page réelle avec des réponses Supabase simulées, comme `scripts/oauth_flow_test.ts` | Notre page, données factices |
| Écrans de l'app (« Agents autorisés », « Connecter un agent », révocation) | **Automatique** : `xcrun simctl io recordVideo` et `adb emu screenrecord` pilotés par les tests d'UI existants | Nos apps, compte de test |
| Codex CLI | **Automatique** : script de terminal (VHS ou asciinema) qui tape les commandes ; la partie navigateur est la séquence `/oauth/` ci-dessus | Pas de compte requis pour la partie affichée |
| **ChatGPT web** | **Toi**, avec ton compte (Cmd + Maj + 5 sur Mac, fenêtre seule) | Interface d'un tiers derrière connexion ; automatiser chatgpt.com est fragile et contraire à ses conditions |
| **Claude web** | **Toi**, avec ton compte | Idem |

Pour les deux enregistrements manuels, je fournis un script plan par plan (quoi cliquer, combien de temps rester sur
chaque écran) ; tu enregistres brut, sans te soucier du rythme. Un script `scripts/guide-media.sh` (ffmpeg) recadre,
accélère les temps morts, incruste les sous-titres, assemble avec la séquence `/oauth/` automatique, compresse et
vérifie la taille. Ta part : environ **10 minutes de capture**, une fois, puis à chaque changement visible.

### 10.4 Tenir le guide à jour

- **Texte d'abord** : les étapes sont en texte, avec le vocabulaire exact des boutons ; une vidéo périmée reste
  compréhensible, un texte périmé non. On corrige le texte le jour même, la vidéo ensuite.
- **Contrôle mensuel automatique** (workflow planifié GitHub Actions) : liens des sources (§11) et du lien Claude
  répondent ; empreinte du texte des pages d'aide officielles citées comparée à la précédente ; en cas d'écart,
  ouverture d'un ticket « Guide de connexion : revérifier <client> » avec le diff. Aucune connexion aux comptes.
- **Recette trimestrielle** manuelle (ticket ouvert par le même workflow) : refaire les trois parcours avec un compte
  réel, mettre à jour « Vérifié le », réenregistrer seulement la vidéo qui a changé.
- Signal utilisateur : le bouton « Besoin d'aide ? » de `/oauth/` et les échecs comptés par la page (délai Codex,
  refus) indiquent quel parcours casse en premier.
- Le guide change aussi à chaque lot livré (lien Claude dans l'app au lot 1, approbation dans l'app au lot 2, jeton au
  lot 3, fiches d'annuaire aux lots 4 et 5) : chaque PR de lot met à jour sa section du guide.

## 11. Sources (consultées le 2026-12-07)

- Claude, connecteurs personnalisés : https://support.claude.com/en/articles/11175166-getting-started-with-custom-connectors-using-remote-mcp,
  https://claude.com/docs/connectors/custom/add-unlisted.md, mobile : https://support.claude.com/en/articles/11176164
- Claude, authentification, CIMD/DCR, retour : https://claude.com/docs/connectors/building/authentication.md
- Claude, annuaire et lien pré-rempli : https://claude.com/docs/connectors/building/submission.md,
  https://claude.com/docs/connectors/building/directory-vs-custom.md
- ChatGPT, serveur MCP personnalisé : https://help.openai.com/en/articles/12584461,
  https://developers.openai.com/api/docs/guides/developer-mode.md
- ChatGPT, authentification : https://developers.openai.com/apps-sdk/build/auth ; soumission :
  https://developers.openai.com/plugins/deploy/submission ; annuaire : https://help.openai.com/en/articles/11487775 ;
  Dots : https://help.openai.com/en/articles/20001530 ; navigateur en nuage : https://help.openai.com/en/articles/20001280
- Codex : https://learn.chatgpt.com/docs/extend/mcp?surface=cli ; source `codex-rs/cli/src/mcp_cmd.rs`,
  `codex-rs/rmcp-client/src/oauth.rs`, `perform_oauth_login.rs` (`DEFAULT_OAUTH_TIMEOUT_SECS = 300`),
  `oauth_client_registration.rs`, `app-server-protocol/…/McpServerOauthLoginParams.ts` ; tickets openai/codex #57061 et #8835
- Supabase OAuth 2.1 : https://supabase.com/docs/guides/auth/oauth-server/oauth-flows,
  https://supabase.com/docs/guides/auth/oauth-server/getting-started,
  https://supabase.com/docs/guides/auth/oauth-server/token-security,
  https://supabase.com/docs/guides/auth/oauth-server/mcp-authentication ; passkeys (bêta) :
  https://supabase.com/docs/guides/auth/passkeys
- §9 : https://developers.openai.com/apps-sdk/deploy/connect-chatgpt,
  https://help.openai.com/articles/20001256-plugins-in-chatgpt-and-codex, https://help.openai.com/en/articles/11391654,
  https://learn.chatgpt.com/docs/enterprise/plugin-management, https://claude.com/docs/connectors/getting-started.md,
  https://openai.com/brand/
- MCP 2025-11-25, autorisation : https://modelcontextprotocol.io/specification/2025-11-25/basic/authorization ;
  élicitation par URL (SEP-1036) : https://modelcontextprotocol.io/specification/2025-11-25/client/elicitation
