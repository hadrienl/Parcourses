# #158, lot 3 : jeton personnel

> Design du lot 3 de l'étude `158-connexion-agents.md` (§4 D, §6). Décision du 2026-12-18 : jeton personnel accepté,
> **90 jours par défaut**, présenté d'abord pour Codex, déconseillé sur Claude Team/Enterprise. Branche empilée sur
> le lot 1 (`feat/158-connecter-agent`, PR #283).

> **2026-12-22 (#313)** : dans les apps, Grok remplace Codex, dont les commandes et la configuration ont été retirées.
> Marche à suivre de Grok : grok.com/connectors, « New Connector », « Custom », adresse du serveur, connexion
> (https://docs.grok.com/grok/connectors). Le texte ci-dessous décrit la version d'origine.

## 1. Périmètre

| Partie | Contenu |
| --- | --- |
| Base | Table `menus.agent_tokens`, actions `token_create` et `agent_revoke`, `agent_grants` qui liste aussi les jetons, RPC anonyme `public.menus_token_execute` |
| `menus-mcp` | Un `Authorization: Bearer pcs_…` passe par `menus_token_execute` ; tout autre jeton suit le chemin OAuth actuel |
| Apps iOS et Android | Création d'un jeton (calendriers, droits, durée), affichage unique, commandes Codex au jeton ; jetons dans « Agents connectés », révocables |

Hors périmètre : ChatGPT (n'accepte pas de jeton fixe), rotation automatique, création d'un jeton depuis le web.

## 2. Vérifications faites (codex-cli 0.177.4, serveur local, `CODEX_HOME` jetable)

- `codex mcp add parcourses --url … --bearer-token-env-var PARCOURSES_TOKEN` : serveur ajouté, **aucune tentative
  OAuth, aucun appel réseau, aucun navigateur**.
- `[mcp_servers.parcourses] http_headers = { Authorization = "Bearer pcs_…" }` dans `config.toml` : lu par Codex
  (`codex mcp list` : « Auth : Bearer token »). C'est la forme qui marche aussi pour l'app Codex et l'extension, qui
  ne voient pas forcément les variables d'un `~/.zshrc`.

## 3. Base de données (une migration)

```sql
create table menus.agent_tokens (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users on delete cascade,
  name text not null check (char_length(name) between 1 and 60),
  token_hash bytea not null unique,           -- SHA-256 du jeton ; le jeton n'est jamais stocké
  hint text not null,                         -- « pcs_7Kf2… », pour reconnaître le jeton dans la liste
  created_at timestamptz not null default now(),
  expires_at timestamptz not null,
  last_used_at timestamptz,
  revoked_at timestamptz
);
-- RLS activée, aucune politique : seules les fonctions `security definer` y touchent.
```

- **Jeton** : `pcs_` + 32 octets aléatoires en base64url (43 caractères), tirés **en base** (`extensions.gen_random_bytes`).
  Haché en SHA-256 (le jeton a 256 bits d'entropie : un hachage lent n'apporte rien).
- **Droits** : lignes de `menus.agent_grants` avec `client_id = 'pat:<id>'`. `menus.access`, le refus des actions hors
  menus (`agent_action_denied`), le contrôle d'idempotence et le retrait des droits d'un membre retiré du calendrier
  restent **les mêmes que pour un client OAuth**, sans code de plus.
- **`token_create`** (session de l'app seulement, `cid` nul) : `{name, days: 30|90|365, calendars: [{id, writable}]}`,
  au moins un calendrier, chacun vérifié par `menus.access(u, cal, writable)`. 10 jetons actifs au plus par compte.
  Renvoie `{id, token, hint, expires_at}`. **Le résultat gardé dans `menus.requests` pour l'idempotence omet
  `token`** : une requête rejouée renvoie `{id, token: null, replayed: true}`, et l'app dit « Le jeton a été créé
  mais n'a pas pu s'afficher : révoquez-le et recommencez ».
- **`agent_grants`** : la jointure sur `auth.oauth_clients` devient une union avec les jetons ; chaque ligne porte
  `kind` (`oauth` ou `token`), et pour un jeton `client_name` (son nom), `hint`, `expires_at`, `last_used_at`.
- **`agent_revoke`** sur `pat:<id>` : `revoked_at = now()` et suppression des droits ; le jeton disparaît de la
  liste, comme un client OAuth révoqué.
- **`public.menus_token_execute(p_token, p_action, p_args)`**, `security definer`, accordée à `anon` seulement :
  1. jeton au format `pcs_` + 43 caractères, sinon refus ;
  2. ligne trouvée par `token_hash`, non révoquée, non expirée, compte non suspendu (`auth.users.banned_until`) ;
  3. `last_used_at` mis à jour au plus une fois par heure (pas une écriture par appel) ;
  4. `set_config('request.jwt.claims', {sub, role: 'menu_agent', client_id: 'pat:<id>'}, true)` et
     `set_config('menus.token_id', <id>, true)`, puis `menus.run(p_action, p_args)`.
  Échec : `invalid_token` (une seule erreur pour inconnu, expiré, révoqué ou suspendu).
- **`menus.run`** : le contrôle « session OAuth encore ouverte » (`auth.sessions`) devient, pour un `client_id`
  commençant par `pat:`, « `menus.token_id` posé par `menus_token_execute` et égal à l'id du client » ; un JWT qui
  porterait `pat:` sans passer par cette fonction est refusé (`session_revoked`).
- Suppression du compte : cascade. Suspension : la fonction refuse déjà le jeton ; les nettoyages de modération qui
  retirent des `agent_grants` couvrent aussi les jetons.

## 4. `menus-mcp`

- `Authorization: Bearer pcs_…` → appels `rpc/menus_token_execute` avec la clé publique seule (`apikey`), le jeton
  dans le **corps** (jamais dans l'URL), au lieu de `rpc/menus_execute` avec le JWT. Tout le reste (outils,
  schémas, réponses) est commun.
- Jeton refusé : `401 invalid_token` avec `WWW-Authenticate: Bearer error="invalid_token"` (sans
  `resource_metadata` : un client configuré avec un jeton n'a pas à basculer vers OAuth).
- Rien n'est journalisé du jeton (la fonction ne journalise ni en-têtes ni corps aujourd'hui ; un test le garde).

## 5. Écrans (iOS et Android, mêmes noms)

**Codex** devient : « Avec un jeton (recommandé) » puis « Avec le navigateur » (la commande du lot 1).

1. **Créer un jeton** : nom (« Codex » par défaut), calendriers (comme la page `/oauth/` : lecture seule par défaut,
   le calendrier unique coché d'office), durée **30 jours / 90 jours / 1 an**, 90 par défaut. Bouton « Créer le
   jeton ».
2. **Jeton créé** (affiché une seule fois) : `pcs_…` en chasse fixe, « Copier le jeton », puis deux blocs :
   - Terminal (CLI) : `export PARCOURSES_TOKEN=pcs_…` (à mettre dans `~/.zshrc`), puis
     `codex mcp add parcourses --url … --bearer-token-env-var PARCOURSES_TOKEN` ;
   - App Codex ou extension : le bloc `config.toml` avec `http_headers`.
   Texte : « Ce jeton donne accès à vos menus comme vous l'avez choisi. Ne le partagez pas ; il ne sera plus
   affiché. » Fermer l'écran ne le montre plus jamais.
3. **Claude** : sous « Ajouter à Claude », un lien secondaire « Utiliser un jeton à la place » avec l'avertissement
   « Déconseillé sur Claude Team ou Enterprise : la clé serait partagée par toute l'organisation. » Dans la fenêtre
   de Claude, choisir « API key », coller le jeton et sélectionner « Authorization: Bearer », comme indiqué dans [la documentation de Claude](https://support.claude.com/en/articles/11175166-get-started-with-custom-connectors-using-remote-mcp) (connexion réelle à vérifier en recette, #171).
4. **Autre agent** : « Créer un jeton » aussi, avec l'en-tête `Authorization: Bearer …` à configurer.
5. **Agents connectés** : un jeton s'affiche « Codex · jeton pcs_7Kf2… », « Expire le 18 mars 2027 »,
   « Utilisé pour la dernière fois le … » ou « Jamais utilisé », « Expiré » le cas échéant ; « Révoquer ».

**Transmettre le jeton à l'ordinateur** : il est créé sur le téléphone mais sert sur l'ordinateur.
iOS : presse-papiers universel (le Mac le reçoit), **effacé au bout de 10 minutes**, sans `localOnly` ;
feuille de partage (AirDrop). Android : presse-papiers marqué sensible (`EXTRA_IS_SENSITIVE`, aperçu masqué) et
feuille de partage (Quick Share, e-mail).

## 6. Sécurité

- Secret durable chez l'utilisateur, assumé par la décision : 90 jours par défaut, 1 an au plus, révocation
  immédiate, « utilisé pour la dernière fois », droits limités aux calendriers choisis, même rôle `menu_agent` et
  mêmes actions refusées qu'un client OAuth, droits revérifiés à chaque appel.
- Seul le hachage est en base ; le jeton n'apparaît ni dans `menus.requests`, ni dans une URL, ni dans un journal.
- RPC anonyme : 256 bits d'entropie, deviner un jeton est hors de portée ; une seule erreur pour tous les refus.
- Préfixe `pcs_` reconnaissable (scanners de secrets) ; enregistrement auprès de GitHub hors périmètre.
- Presse-papiers : effacement à 10 minutes (iOS), marque sensible (Android).

## 7. Tests

- pgTAP `65_agent_tokens.test.sql` : création (droits, plafond de 10, durée, au moins un calendrier, jeton absent de
  `menus.requests`), appel par jeton (lecture, écriture selon le droit, actions refusées), expiré, révoqué, compte
  suspendu, faux `pat:` dans un JWT, membre retiré du calendrier, `last_used_at` limité, suppression du compte.
- Deno (`protocol_test.ts`) : aiguillage `pcs_` vers `menus_token_execute`, jeton dans le corps, 401 sans
  `resource_metadata`, jeton OAuth inchangé.
- iOS et Android : création (vecteurs partagés pour les commandes au jeton, comme au lot 1), affichage unique,
  liste et révocation ; test d'interface du parcours Codex au jeton.

Photos (#182) : PostgREST ne lit pas un jeton `pcs_`. `menu-images` le transmet donc à `menus_token_execute`
(`image_access`, qui exige le droit d'écriture, puis `entry_create` / `entry_update`), avec la clé publique.

Déploiement : migration, `menu-images` et `menus-mcp` en production **seulement avec l'accord de l'utilisateur**.

## 8. Décisions validées le 18 décembre 2026

1. **Transmission** : presse-papiers universel à expiration de 10 minutes sur iOS, presse-papiers marqué sensible sur Android, feuille de partage, sans QR code.
2. **Durées** : 30 jours, 90 jours (par défaut), 1 an, sans durée illimitée.
3. **Plafond** : 10 jetons actifs par compte.
