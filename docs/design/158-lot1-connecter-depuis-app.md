# #158, lot 1 : connecter un agent depuis l'app

> Design du lot 1 de l'étude `158-connexion-agents.md` (§4 A2 et E1, §6). Décisions du 2026-12-18 appliquées :
> pré-cochage du calendrier unique **en lecture seule**, jamais en écriture ; annuaires reportés.
> Aucune migration, aucune table. Lots suivants : 3 (jeton personnel), puis 2 (approbation dans l'app).

> **2026-12-22 (#313)** : dans les apps, Grok remplace Codex, dont les commandes et la configuration ont été retirées.
> Marche à suivre de Grok : grok.com/connectors, « New Connector », « Custom », adresse du serveur, connexion
> (https://docs.grok.com/grok/connectors). Le texte ci-dessous décrit la version d'origine.

## 1. Périmètre

| Partie | Contenu |
| --- | --- |
| Apps iOS et Android | Section « Connecter un agent » dans la feuille « Agents autorisés » : Claude (lien pré-rempli), Codex (commande), ChatGPT (aide), autre agent (adresse) |
| Page `/oauth/` | Consentement en un écran (A2) : calendrier unique pré-coché en lecture seule, libellés resserrés |
| `menus-mcp` | `title` sur chaque outil et sur le serveur, annotations corrigées |

Hors périmètre : jeton personnel (lot 3, la commande Codex y passera au jeton), approbation par QR (lot 2), guide
avec vidéos (#171), annuaires (reportés).

## 2. Écrans des apps

La feuille « Agents autorisés » (iOS `MenusView.agentsSheet`, Android `MenuAgents`) devient :

```text
Agents autorisés                                   Fermer
──────────────────────────────────────────────────────────
Connecter un agent
  Claude                                              ›
  Codex                                               ›
  ChatGPT                                             ›
  Autre agent (adresse MCP)                           ›
Agents connectés
  Claude                                        Révoquer
  …   (« Aucun agent connecté » si vide)
```

Chaque ligne ouvre une page de détail (iOS : `NavigationLink` dans le `NavigationStack` existant ; Android : contenu
du dialogue remplacé, avec « Retour », sans nouvelle route : l'état `agentClient` est gardé à la rotation comme le
reste de `MenusState`).

| Client | Texte | Actions |
| --- | --- | --- |
| **Claude** | « Ouvre claude.ai avec Parcourses déjà rempli. Confirmez « Ajouter », puis « Connecter » et choisissez vos calendriers. Claude Team ou Enterprise : demandez à un propriétaire de l'organisation d'ajouter le connecteur. » | **« Ajouter à Claude »** (bouton plein, ouvre le lien dans le navigateur) ; « Envoyer le lien vers mon ordinateur » (feuille de partage) |
| **Codex** | « Dans un terminal, sur la machine où tourne Codex (CLI, app ou extension) : » puis le bloc de commande ; « Votre navigateur s'ouvre : choisissez vos calendriers dans les 5 minutes. Si le navigateur est sur une autre machine, lancez ensuite `codex mcp login parcourses --no-browser`. » | **« Copier la commande »** ; « Partager la commande » |
| **ChatGPT** | « ChatGPT Business, Enterprise ou Edu, sur le web : Plugins → « + » → « Add custom MCP server », collez l'adresse, authentification OAuth. ChatGPT Pro : lecture seule. ChatGPT Free, Go et Plus ne permettent pas encore d'ajouter Parcourses. » | « Copier l'adresse » ; « Partager » |
| **Autre agent** | « Ajoutez cette adresse comme serveur MCP distant avec OAuth. » + adresse sélectionnable | « Copier l'adresse » ; « Partager » (l'actuel « Copier ou partager l'adresse MCP ») |

Contenus générés (noms identiques sur les deux plateformes) :

- `AgentClient` : `claude`, `codex`, `chatgpt`, `other`.
- `AgentConnection.claudeURL(endpoint)` :
  `https://claude.ai/customize/connectors?modal=add-custom-connector&connectorName=Parcourses&connectorUrl=<endpoint encodé>`
  (encodage strict RFC 3986 : seuls `A–Z a–z 0–9 - . _ ~` restent en clair).
- `AgentConnection.codexCommand(endpoint)` : `codex mcp add parcourses --url <endpoint>`. **Vérifié** le 2026-12-18
  avec codex-cli 0.177.4, contre un serveur OAuth local et un `CODEX_HOME` jetable : `add` enregistre le serveur, puis
  « Detected OAuth support. Starting OAuth flow… » (DCR, PKCE, ouverture du navigateur). La documentation de Codex
  ne présente que `codex mcp login`, mais enchaîner les deux ferait une seconde connexion. L'adresse est mise entre
  apostrophes si elle contient un caractère actif dans un shell (`?` est un joker de zsh).
- Vecteurs partagés `shared/test-vectors/agent-connection/` (`001-claude-url.json`, `002-codex-command.json`),
  référence `shared/reference/agent_connection.ts`, lus par les tests des deux plateformes.

L'adresse reste celle de la passerelle (`menusEndpoint`), jamais codée en dur dans l'écran. Sans adresse (pas de
Supabase configuré), la section « Connecter un agent » est masquée comme l'adresse aujourd'hui.

Copie : iOS `UIPasteboard.general.string` (presse-papiers universel, pour coller sur le Mac), Android `LocalClipboard`,
sans marque « sensible » : rien de secret. Confirmation « Commande copiée » ou « Adresse copiée » sous le bouton,
annoncée (VoiceOver, région live TalkBack), identique sur les deux plateformes, Android 13+ compris.

Accessibilité : bloc de commande en police à chasse fixe, sélectionnable, coupé sur plusieurs lignes à 200 % ; les
boutons gardent leur libellé (pas d'icône seule). Identifiants de test communs : `agentsConnectClaude`,
`agentsConnectCodex`, `agentsConnectChatGPT`, `agentsConnectOther`, `agentsClaudeOpen`, `agentsCodexCommand`,
`agentsCodexCopy`, `menusAgentsEndpoint`, `agentsEndpointCopy`, `agentsCopied`.

## 3. Page `/oauth/` (A2)

- **Pré-cochage** : s'il y a exactement un calendrier, il est coché et son droit est **« Lecture seule »**.
  Plusieurs calendriers : aucun n'est coché. L'écriture n'est jamais présélectionnée par ce pré-cochage. Règle pure
  dans `flow.js` (`preselectedCalendar(calendars)`), testée dans `scripts/oauth_flow_test.ts`.
- **Droit par défaut quand l'utilisateur coche lui-même** : « Lecture seule » partout (décision du coordinateur,
  §6) ; « Lecture et écriture » se choisit dans le menu du calendrier.
- **Un écran** : titre « <client> demande un accès », hôte de retour juste dessous, calendriers, puis
  « Autoriser » / « Refuser » en bas ; la ligne « Informations d'identité demandées : openid email » passe en note
  discrète sous les boutons ; le paragraphe d'aide des calendriers est raccourci (l'effet du droit choisi reste
  affiché sous chaque calendrier). « Autoriser » reste actif sans calendrier coché et affiche l'erreur actuelle sous
  les boutons : un bouton désactivé n'expliquerait pas pourquoi et ne prendrait pas le focus.
- **Compatibilité** : la page n'appelle que Supabase Auth et `menus_execute` (`calendars_list`, `agent_grant`),
  inchangés ; elle ne dépend pas de `menus-mcp`. Elle peut être publiée avant ou après le déploiement de la fonction.
- Le parcours d'identification (e-mail, code) ne change pas : il disparaîtra du chemin principal au lot 2.

## 4. `menus-mcp`

| Outil | `title` | readOnly | destructive | idempotent |
| --- | --- | --- | --- | --- |
| `calendars_list` | Lister les calendriers | oui | non | oui |
| `calendar_entries_list` | Lire les menus d'une période | oui | non | oui |
| `calendar_entry_get` | Lire une recette | oui | non | oui |
| `calendar_entry_create` | Ajouter un plat | non | **non** | oui |
| `calendar_entry_update` | Modifier un plat | non | **oui** (était non) | oui |
| `calendar_entry_delete` | Supprimer un plat | non | oui | oui |

`idempotentHint: true` est conservé sur les écritures : `request_id` est dédoublonné en base (`menus.requests`), et
`update` exige la révision courante, donc un même appel rejoué n'a pas d'effet de plus. Le commentaire du code le
dira. `destructiveHint` passe à `true` pour `update` (il remplace des données existantes, au sens de la
spécification MCP). `serverInfo` reçoit `title: "Parcourses"` et la version passe à `1.1.0`. Les annotations sont
déclarées par outil dans le tableau `tools` au lieu d'être déduites du nom.

**Déploiement** : le code est dans la PR ; le déploiement de `menus-mcp` en production attend l'accord explicite de
l'utilisateur, après fusion.

## 5. Sécurité

- Aucun secret nouveau : le lien Claude et la commande Codex ne contiennent que l'adresse publique du serveur.
  Claude affiche lui-même un avertissement « valeurs venues d'un lien externe » avant l'ajout.
- Pré-cochage limité au cas d'un seul calendrier et à la lecture : l'utilisateur doit toujours cliquer
  « Autoriser », voit le nom du client et l'hôte de retour ; aucune écriture accordée sans geste explicite.
- Les annotations ne changent aucun droit : `menus_execute` et les politiques RLS restent la seule autorité.
- Aucune table, aucune migration, aucune configuration Auth modifiée.

## 6. Décisions (coordinateur, 2026-12-18)

1. **Droit par défaut** : « Lecture seule » partout quand on coche un calendrier, dans la ligne de la décision de
   l'utilisateur (jamais l'écriture d'office).
2. **Une seule PR** pour le lot, page `/oauth/` comprise ; sa fusion publie le site et attend l'accord de
   l'utilisateur. Aucun ordre imposé avec le déploiement de `menus-mcp` (§3, compatibilité).

## 7. Tests

- Deno : `protocol_test.ts` (chaque outil a un `title`, tableau d'annotations ci-dessus, `serverInfo.title`) ;
  `scripts/oauth_flow_test.ts` (`preselectedCalendar` : 0, 1 calendrier, plusieurs ; page : calendrier unique coché
  en lecture seule et accordé en un geste, lecture seule par défaut parmi plusieurs, écriture au choix) ;
  `shared/reference/agent_connection.test.ts` (vecteurs).
- iOS : tests unitaires `AgentConnectionTests` sur le vecteur partagé ; test d'interface : état vide →
  « Connecter mon agent » → Codex → commande visible et copiée.
- Android : tests unitaires sur le même vecteur ; test Compose de la feuille (sections, détail Codex, retour).
- `SYNC.md` : nouvelle ligne, écarts éventuels (confirmation de copie système d'Android 13+).
