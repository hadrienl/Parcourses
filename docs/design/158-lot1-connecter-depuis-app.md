# #158, lot 1 : connecter un agent depuis l'app

> Design du lot 1 de l'étude `158-connexion-agents.md` (§4 A2 et E1, §6). Décisions du 2026-12-18 appliquées :
> pré-cochage du calendrier unique **en lecture seule**, jamais en écriture ; annuaires reportés.
> Aucune migration, aucune table. Lots suivants : 3 (jeton personnel), puis 2 (approbation dans l'app).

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
| **Codex** | « Dans un terminal, sur la machine où tourne Codex (CLI, app Mac ou extension) : » puis le bloc de commande ; « La connexion ouvre votre navigateur : validez dans les 5 minutes. Navigateur sur une autre machine : `codex mcp login parcourses --no-browser`. » | **« Copier la commande »** ; « Partager » |
| **ChatGPT** | « ChatGPT Business, Enterprise ou Edu, sur le web : Plugins → « + » → « Add custom MCP server », collez l'adresse, authentification OAuth. ChatGPT Pro : lecture seule. ChatGPT Free, Go et Plus ne permettent pas encore d'ajouter Parcourses. » | « Copier l'adresse » ; « Partager » |
| **Autre agent** | « Ajoutez cette adresse comme serveur MCP distant avec OAuth. » + adresse sélectionnable | « Copier l'adresse » ; « Partager » (l'actuel « Copier ou partager l'adresse MCP ») |

Contenus générés (noms identiques sur les deux plateformes) :

- `AgentClient` : `claude`, `codex`, `chatgpt`, `other`.
- `AgentConnection.claudeURL(endpoint)` :
  `https://claude.ai/customize/connectors?modal=add-custom-connector&connectorName=Parcourses&connectorUrl=<endpoint encodé>`
  (encodage strict RFC 3986 : seuls `A–Z a–z 0–9 - . _ ~` restent en clair).
- `AgentConnection.codexCommand(endpoint)` :
  `codex mcp add parcourses --url <endpoint> && codex mcp login parcourses` (une seule ligne à coller).
- Vecteur partagé `shared/test-vectors/agent-connection/v1.json` (adresse → lien Claude, commande Codex), lu par
  les tests des deux plateformes.

L'adresse reste celle de la passerelle (`menusEndpoint`), jamais codée en dur dans l'écran. Sans adresse (pas de
Supabase configuré), la section « Connecter un agent » est masquée comme l'adresse aujourd'hui.

Copie : iOS `UIPasteboard.general.string` puis confirmation « Commande copiée » (annonce VoiceOver) ; Android
`ClipboardManager.setPrimaryClip`, confirmation par snackbar sauf sur Android 13+ où le système l'affiche déjà.

Accessibilité : bloc de commande en police à chasse fixe, sélectionnable, coupé sur plusieurs lignes à 200 % ; les
boutons gardent leur libellé (pas d'icône seule). Identifiants de test communs : `agentsConnectClaude`,
`agentsConnectCodex`, `agentsConnectChatGPT`, `agentsConnectOther`, `agentsClaudeOpen`, `agentsCodexCommand`,
`agentsCodexCopy`.

## 3. Page `/oauth/` (A2)

- **Pré-cochage** : s'il y a exactement un calendrier, il est coché et son droit est **« Lecture seule »**.
  Plusieurs calendriers : aucun n'est coché. L'écriture n'est jamais présélectionnée par ce pré-cochage. Règle pure
  dans `flow.js` (`initialSelection(calendars)`), testée dans `scripts/oauth_flow_test.ts`.
- **Droit par défaut quand l'utilisateur coche lui-même** : aujourd'hui « Lecture et écriture ». *Question 1 (§6).*
- **Un écran** : titre « <client> demande un accès », hôte de retour juste dessous, calendriers, puis
  « Autoriser » / « Refuser » en bas ; la ligne « Informations d'identité demandées : openid email » passe en note
  discrète sous les boutons ; le paragraphe d'aide des calendriers est raccourci à deux phrases (l'effet du droit
  choisi reste affiché sous chaque calendrier). « Autoriser » est désactivé tant qu'aucun calendrier n'est coché, au
  lieu de l'erreur actuelle.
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

## 6. Questions

1. **Droit par défaut quand on coche un calendrier** : rester « Lecture et écriture » (comportement validé en #158)
   ou passer à « Lecture seule » partout, cohérent avec le pré-cochage ? *Recommandé : lecture seule partout*
   (moindre privilège, une seule règle à expliquer ; l'écriture se choisit en un geste).
2. **PR et site** : la PR touche `site/oauth/**`, dont la fusion publie le site. *Recommandé : une seule PR pour le
   lot*, la fusion valant publication de la page ; sinon, scinder la page dans une PR séparée.

## 7. Tests

- Deno : `protocol_test.ts` (chaque outil a un `title`, tableau d'annotations ci-dessus, `serverInfo.title`) ;
  `scripts/oauth_flow_test.ts` (`initialSelection` : 0, 1 calendrier en lecture seule ou éditeur, plusieurs).
- iOS : tests unitaires `AgentConnectionTests` sur le vecteur partagé ; test d'interface : état vide →
  « Connecter mon agent » → Codex → commande visible et copiée.
- Android : tests unitaires sur le même vecteur ; test Compose de la feuille (sections, détail Codex, retour).
- `SYNC.md` : nouvelle ligne, écarts éventuels (confirmation de copie système d'Android 13+).
