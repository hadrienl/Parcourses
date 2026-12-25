# #237 : modifier les calendriers autorisés en reconnectant l'agent

> Validée par l'utilisateur le 25 décembre 2026 (décisions au §9). Les §5 à §8 décrivent la réalisation, corrigée après une troisième relecture.
> Maquette : `237-calendriers-autorises.html` (à ouvrir dans un navigateur). Contexte : #158, `158-lot2-approbation-app.md`.

## 1. Cause

À la reconnexion, Supabase Auth approuve la demande d'office, et notre page suit ce retour sans rien afficher.

1. L'agent ouvre `/auth/v1/oauth/authorize`. Auth enregistre une demande et renvoie **toujours** vers notre page `/oauth/?authorization_id=…` ([authorize.go][auth], `OAuthServerAuthorize`).
2. La page lit la demande : `GET /auth/v1/oauth/authorizations/{id}` (`site/oauth/oauth.js`, fonction `consent`).
3. Si un accord non révoqué couvre déjà les portées demandées, cette lecture **approuve** la demande et ne rend que `redirect_url` ([authorize.go][auth], `OAuthServerGetAuthorization`, `shouldAutoApprove`).
4. La page repart aussitôt : `if(details.redirect_url){redirect(details.redirect_url);…return;}`. Le sélecteur, construit plus bas, n'est jamais atteint.

La révocation dans l'app débloque la situation parce que `agent_revoke` pose `auth.oauth_consents.revoked_at` (`20261219200001_agent_tokens.sql`) : l'étape 3 ne s'applique plus.

Ce dernier point renseigne aussi sur ChatGPT. Si « Reconnecter » se contentait de réutiliser ses jetons, révoquer l'accord n'aurait pas fait réapparaître le sélecteur. ChatGPT repasse donc par notre page, avec le même client OAuth. OpenAI le confirme en partie : ChatGPT enregistre un client par connexion au serveur MCP, puis [le réutilise][openai]. C'est une déduction, à confirmer en recette (§8).

**Le passage par l'app n'a pas ce défaut.** Depuis le lot 2 de #158, « Approuver une connexion » lit la demande sans appeler Auth et présélectionne les droits existants (`oauth_pairing_service`, `claim` ; `Pairing.swift`, `initialRights`). Restent touchés le code e-mail et la session web gardée 30 minutes.

## 2. Reconnexion ou renouvellement automatique ?

| Situation | Ce que reçoit Parcourses | Page affichée |
| --- | --- | --- |
| Renouvellement automatique | `POST /oauth/token`, `grant_type=refresh_token` ([RFC 6749, §6][rfc6749]) | Jamais |
| Reconnexion demandée | Nouvelle demande `authorize` dans un navigateur | Toujours |
| Agent qui a perdu sa session et redemande l'accès | Nouvelle demande `authorize` dans un navigateur | Toujours |

- Le renouvellement se distingue donc sans ambiguïté : il ne passe pas par la page.
- Les deux dernières lignes ne se distinguent pas entre elles. Le paramètre `prompt=consent` ([OpenID Connect][oidc]) servirait à cela, mais Supabase l'ignore, et ni [OpenAI][openai] ni [Anthropic][claude] ne documentent son envoi. La [spécification MCP][mcp] n'en parle pas.
- Supabase n'a pas de réglage pour redemander l'accord. La demande est [ouverte chez eux][issue], sans réponse.

**Conséquence :** toute arrivée sur la page est un passage dans un navigateur. On y montre toujours le sélecteur. C'est aussi ce que recommande la [RFC 8252, §8.6][rfc8252] : ne pas traiter une demande sans interaction quand l'identité du client n'est pas assurée, même déjà approuvée.

## 3. Options

| | Principe | Pour | Contre |
| --- | --- | --- | --- |
| **A. Lire la demande avant Auth** (proposé) | Une RPC de lecture dit quel agent demande l'accès, s'il est déjà autorisé et avec quels droits. La page montre le sélecteur, puis appelle Auth au clic | Petit changement. Première connexion : même écran, mêmes règles. Rien d'approuvé avant un geste. « Garder » n'écrit rien | Une migration, qui ajoute une fonction |
| B. Réutiliser le jumelage depuis la page | La page appelle `oauth-pairing` comme le fait l'app | Aucune migration | Ajoute à toutes les connexions web une échéance de 285 s, des quotas et de nouveaux cas de panne |
| C. Retenir `redirect_url` | La page lit Auth, garde le retour, affiche le sélecteur, puis repart | Peu de changement dans la page | `redirect_url` ne dit pas quel est l'agent : RPC nécessaire aussi. Code OAuth émis avant la confirmation. Recharger la page donne une erreur 400 |
| D. Lever l'accord avant la lecture | Une RPC pose `revoked_at`, Auth réaffiche l'accord normal | Écran actuel réutilisé | Écrit dans les tables d'Auth. Abandonner laisse l'accord révoqué |
| E. Page web de gestion des accès | `/oauth/` sans demande : connexion, liste des agents, sélecteur | Indépendante du comportement de l'agent | Nouvel écran à faire connaître. L'utilisateur quitte ChatGPT |

**Choix : A.** Le ticket demande d'utiliser la reconnexion si elle se distingue du renouvellement ; c'est le cas. E reste le repli si la recette montre que ChatGPT ne rouvre pas la page.

## 4. Parcours proposé

1. Dans ChatGPT, l'utilisateur choisit « Reconnecter ». La page s'ouvre.
2. Il s'identifie comme aujourd'hui : app (QR ou code court), code e-mail, ou session gardée 30 minutes. S'il passe par l'app, il y choisit déjà ses calendriers ; la suite concerne le web.
3. Écran d'accord :
   - **agent déjà autorisé** : titre « ChatGPT est déjà autorisé », calendriers et droits actuels présélectionnés ;
   - **première connexion** : écran et règles actuels.
4. Deux boutons pour un agent déjà autorisé :
   - **Enregistrer ces accès** : applique la sélection et revient à l'agent ;
   - **Garder les accès actuels** : revient à l'agent sans rien écrire.
5. Fermer la page ne change rien non plus.

La phrase sur les favoris reste telle quelle : ils sont toujours à disposition de l'agent, sans case ni autorisation (#320).

La page nomme encore l'ancien emplacement des agents, à deux endroits. Les textes suivent #336 : Compte, « Connexion agents ».

Les consignes du serveur MCP gagnent une phrase, pour que l'agent sache répondre à « ajoute mon autre calendrier » : « Pour ajouter ou retirer un calendrier, si la connexion passe par OAuth, l'utilisateur reconnecte Parcourses depuis les réglages de son agent. »

Les apps ne changent pas.

## 5. Fonctionnement

**Nouvelle RPC, en lecture seule :** `public.oauth_request_review(p_authorization_id text)`.

- Elle rend `client_id`, `client_name`, `redirect_uri`, `scope` et `grants` (`calendar_id`, `writable`) quand l'appelant a déjà un accord non révoqué pour ce client, et que cet accord couvre les portées demandées. Sinon elle rend `null`.
- Elle ne lit que des demandes en attente, non expirées et liées à aucun compte (`user_id is null`). Une fois la demande liée, Auth ne tient plus compte de l'accord existant.
- Elle ne lie pas la demande au compte et n'approuve rien. `oauth_pairing_service` lit déjà ces mêmes tables pour l'app.

**Dans la page**, `consent()` commence par cette RPC :

1. `null` : la page lit la demande dans Auth, comme avant. C'est la première connexion, avec un appel de lecture en plus.
2. Agent déjà autorisé : écran avec présélection. Auth n'est pas encore appelé.
3. **Enregistrer** : la page lit la demande dans Auth et garde `redirect_url` en mémoire, écrit les droits (`agent_grant` existant, qui remplace la sélection dans une transaction), puis part vers l'agent.
4. **Garder** : même lecture, puis départ, sans écriture.
5. Si Auth rend un accord à donner au lieu de `redirect_url` (accord révoqué entre-temps), la page affiche l'écran de première connexion. Rien n'est écrit ni approuvé.

Les droits s'écrivent après la réponse d'Auth, et non avant : une demande expirée ou un agent révoqué n'en reçoit donc aucun.

**Aucun retour sans choix.** Un `redirect_url` rendu sans clic n'est jamais suivi. La page dit : « Cette page n'a rien modifié. Relancez la connexion depuis votre agent. »

**Pannes :**

- RPC en échec ou absente : écran « Réessayer ». Pas de repli sur Auth, qui renverrait l'agent sans montrer le choix.
- Auth ou écriture des droits en échec après le clic : message sous le bouton, cases conservées. Un nouveau clic reprend sans redemander le retour déjà obtenu, après avoir vérifié que l'agent n'a pas été révoqué depuis.
- Réponse perdue pendant l'écriture : les droits sont peut-être enregistrés. La page le dit et masque « Garder », qui ne serait plus vrai.
- Demande expirée, ou approuvée sans que la réponse arrive : même message que ci-dessus. Il est exact, car rien n'a été écrit.

**Délai `127.0.0.1` :** compte à rebours actuel, avec le `redirect_uri` de la RPC. À l'expiration, les deux boutons sont désactivés.

**Présélection**, mêmes règles que l'app (`Pairing.swift`, `initialRights`) :

- un droit existant est coché avec son niveau actuel ;
- l'écriture n'est reprise que si l'utilisateur est encore propriétaire ou éditeur ;
- sans aucun droit encore utilisable : calendrier unique coché en lecture seule, sinon rien. « Garder » est alors masqué.

**Fichiers :** une migration et les types générés ; `site/oauth/oauth.js`, `flow.js`, `index.html` ; la phrase dans `menus-mcp/protocol.ts`.

## 6. Cas limites

| Cas | Résultat |
| --- | --- |
| Calendrier supprimé | Droit déjà supprimé en cascade : il n'apparaît pas |
| Partage retiré à l'utilisateur | Calendrier non proposé, et déjà refusé à l'agent (`menus.access`). Enregistrer efface l'ancien droit |
| Partage passé en lecture seule | Présélectionné en lecture seule. « Garder » ne réécrit pas le droit |
| Partage retiré pendant l'affichage | Enregistrer est refusé en bloc : message existant sous le bouton, droits intacts. Recharger la page met la liste à jour |
| Aucun calendrier coché | « Sélectionnez au moins un calendrier. » Tout retirer reste une révocation, dans l'app |
| Fermeture de la page, ou demande expirée avant le clic | Aucun droit écrit. L'accès existant et ses jetons restent valables |
| Panne avant l'écriture des droits | Accès inchangés, sélection gardée à l'écran, nouveau clic possible |
| Agent autorisé sans plus aucun droit, première écriture en échec | Impossible à distinguer d'une révocation : la page demande de relancer depuis l'agent. Aucun accès ouvert |
| Droits enregistrés, réponse perdue | « Garder » disparaît. Nouveau clic : la sélection est réécrite, puis départ |
| Agent révoqué dans l'app pendant l'affichage | Aucun des deux boutons ne recrée l'accès : écran de première connexion |
| Agent qui demande de nouvelles informations d'identité | Écran de première connexion, sans présélection : c'est un nouvel accord |
| Rechargement avant le clic | Même écran, relu |
| Rechargement après le clic | La demande est déjà traitée : écran « Cette demande n'est plus valable ». Les droits enregistrés restent |
| Changement de compte | Possible pour un agent déjà autorisé : la demande n'est liée à un compte qu'au clic. À la première connexion, comme aujourd'hui, il faut relancer depuis l'agent |
| Deux onglets | Même demande : le premier clic la termine, le second n'écrit rien. Demandes différentes : le dernier enregistrement l'emporte |
| Plusieurs agents | Droits par compte **et** par client OAuth : modifier ChatGPT ne touche pas Claude |
| Même client OAuth sur plusieurs sessions | Elles partagent les mêmes droits, comme aujourd'hui |
| Claude | Peut enregistrer un [nouveau client à chaque nouvelle connexion][claude]. C'est alors une première connexion, sans présélection, et l'ancienne ligne reste dans « Connexion agents » |
| Retour `127.0.0.1` (Codex) | Compte à rebours actuel, depuis l'ouverture de la page, grâce à `redirect_uri` |

L'effet est immédiat : `menus.access` relit les droits à chaque appel. `calendars_list` montre la nouvelle sélection sans attendre un nouveau jeton.

## 7. Sécurité

- **Mieux qu'aujourd'hui.** Ouvrir un lien `/oauth/` avec une session gardée suffit actuellement à approuver un agent connu. Il faudra un geste.
- **RPC fermée aux agents.** `security definer`, `search_path` vide, exécution retirée à `public`, `anon` et `menu_agent`, accordée à `authenticated`. Elle refuse un jeton qui porte `client_id`. Un agent ne peut ni la lire ni changer ses propres droits : `agent_grant` lui est déjà refusé.
- **Pas de fuite.** Une demande inconnue, expirée, déjà liée ou d'un agent non autorisé donne la même réponse, `null`. Les droits rendus sont ceux de l'appelant. Le code OAuth, `state` et le défi PKCE ne sont jamais rendus.
- **Identité de l'agent.** La présélection suit le `client_id` enregistré par Auth, jamais le nom, que le client choisit librement. L'hôte de retour reste affiché.
- **Demande lancée par quelqu'un d'autre.** L'écran d'un agent déjà autorisé ajoute : « Vous n'avez pas lancé cette connexion ? Fermez cette page : rien ne sera modifié. » La première connexion garde « Refuser ».
- **Droits.** `agent_grant` revérifie chaque calendrier et annule tout si l'un est refusé.
- **Hors périmètre, à traiter à part.** `agent_revoke` retire l'accord et les droits, mais laisse la session OAuth de l'agent, qui ne lit alors plus aucun calendrier ni favori. L'[API de Supabase][revoke] supprime aussi la session.

## 8. Compatibilité, découpage et tests

**Compatibilité.** Les connexions en service continuent sans action : ni jeton, ni accord, ni droit n'est migré. **La migration passe avant la page** : sans la RPC, la nouvelle page affiche « Réessayer » à toute connexion web. L'ancienne page fonctionne avec la nouvelle base. Retour en arrière : republier l'ancienne page et retirer la phrase MCP ; la RPC peut rester, elle ne fait que lire. La RPC dépend des tables internes d'Auth, comme `oauth_pairing_service` : un test SQL signale un changement de colonnes dans la version locale d'Auth.

**Une seule PR. La fusionner publie le site** (`pages.yml`). Ordre, chaque étape avec accord explicite :

1. appliquer la migration `20261225100001_oauth_request_review.sql` depuis la branche ;
2. vérifier que la RPC répond ;
3. fusionner, ce qui publie la page ;
4. déployer `menus-mcp`, dont la phrase n'est vraie qu'une fois la page en ligne.

**Tests automatiques**

- SQL : privilèges, agent autorisé, non autorisé, révoqué, portées non couvertes, demande expirée, déjà traitée ou déjà liée, jeton d'agent refusé. La lecture laisse la demande en attente et sans compte.
- Bout en bout local : A autorisé, reconnexion, ajout de B, retrait de A ; `calendars_list` de l'agent suit, avec le jeton **déjà émis**. Reconnexion abandonnée : droits identiques, renouvellement par `refresh_token` accepté.
- Page (`oauth_flow_test.ts`) : présélection, rôle réduit, « Garder » après modification des cases, révocation pendant l'affichage, aucun calendrier, demande expirée, réponse perdue, écriture refusée, délai `127.0.0.1`, RPC en échec, double clic, changement de compte.
- Vrai navigateur (`oauth_reconnect_browser_test.ts`) : page publiée et sa règle CSP ; abandon sans effet, « Garder », puis ajout et retrait avec l'ordre Auth, droits, agent ; aucun débordement à 320, 390 et 1024 px, clair et sombre.
- Accessibilité : focus sur le titre, annonces existantes.

**Recette avec ChatGPT** (après mise en ligne)

1. Autoriser A, puis « Reconnecter » : le sélecteur s'affiche, A coché avec son droit.
2. Ajouter B : `calendars_list` rend A et B.
3. Retirer A : `calendars_list` ne rend que B, et lire A est refusé.
4. Reconnecter, puis « Garder les accès actuels » : rien ne change.
5. Reconnecter, puis fermer la page : rien ne change, et l'agent répond encore.
6. Laisser expirer le jeton d'accès : l'agent continue sans afficher la page.

Même essai avec Claude. Si l'étape 1 n'ouvre pas la page, passer à l'option E.

## 9. Décisions produit, validées

- **D1. Montrer le sélecteur à chaque connexion.** Oui. En contrepartie, un appui de plus quand un agent a perdu sa session.
- **D2. Tout retirer depuis le web.** Non. Il faut garder au moins un calendrier ; la révocation reste dans l'app.
- **D3. Page web de gestion des accès (option E).** Pas maintenant, seulement si la recette montre que ChatGPT n'ouvre pas la page.

La fusion (elle publie `site/`) et la mise en production attendent un accord explicite.

[auth]: https://github.com/supabase/auth/blob/513f51435e080d9c41b2844ff1ed007a2b198192/internal/api/oauthserver/authorize.go
[issue]: https://github.com/supabase/auth/issues/2931
[revoke]: https://supabase.com/docs/guides/auth/oauth-server/oauth-flows
[openai]: https://developers.openai.com/plugins/build/auth
[claude]: https://claude.com/docs/connectors/building/authentication
[mcp]: https://modelcontextprotocol.io/specification/2026-07-28/basic/authorization
[oidc]: https://openid.net/specs/openid-connect-core-1_0.html#AuthRequest
[rfc6749]: https://www.rfc-editor.org/rfc/rfc6749#section-6
[rfc8252]: https://www.rfc-editor.org/rfc/rfc8252#section-8.6
