# #158, lot 2 : approuver une connexion OAuth depuis l'app

> Proposition à valider (19 décembre 2026). Étude de départ : `158-connexion-agents.md` (§4 B). Les lots 1 (#283) et 3 (#286) sont fusionnés. Les décisions du 18 décembre restent acquises : approbation par QR, ouverture de l'app ou code court comme chemin principal, code e-mail en secours, calendrier unique précoché en lecture seule, écriture choisie explicitement.

## 1. Parcours

Sur `/oauth/`, si une session web valable a déjà été reprise, conserver le consentement web existant (un geste pour le calendrier unique). Sinon, afficher prioritairement « Approuver dans Parcourses » :

- Ordinateur : QR à scanner avec l'appareil photo du téléphone, code court lisible et copiable, état « En attente de votre accord ».
- Téléphone : bouton « Ouvrir dans Parcourses », code court en secours. Aucun transfert de session entre l'app et le navigateur.
- Lien « Utiliser un code e-mail » : bascule vers la page actuelle, avec son parcours de reprise, d'erreur et d'accessibilité. Fermer le jumelage côté serveur avant de commencer l'identification e-mail.

Le code court reste utilisable depuis Menus → Agents autorisés → Approuver une connexion. Ce point d'entrée est identique sur iOS et Android. Un lien ouvert pendant le démarrage ou un changement de compte est retenu jusqu'à la disponibilité de la session, comme les invitations existantes. La session active est affichée avant l'accord. Un compte anonyme ou suspendu ne peut pas approuver. Si l'app n'est pas connectée avec un compte e-mail, proposer la connexion existante, puis revenir à la demande si elle est encore valide.

La feuille native présente le nom du client et son hôte de retour, les informations d'identité demandées (scopes), le compte actif, le code de l'écran d'origine à vérifier et les calendriers accessibles. Le calendrier unique est sélectionné en lecture seule. Plusieurs calendriers restent décochés. L'écriture n'est proposée qu'aux propriétaires et éditeurs et doit être choisie. « Autoriser » nécessite au moins un calendrier et la confirmation explicite que la connexion a été demandée par la personne. « Refuser » transmet un refus OAuth. Fermer la feuille libère une réservation avant envoi de l'accord et permet de recommencer pendant la durée restante.

Après autorisation, l'app affiche « Accord enregistré. Revenez à l'agent sur l'écran qui a lancé la connexion : il la termine. », puis « Claude est connecté. » seulement quand le serveur confirme que l'agent a ouvert sa session (#335, action `status`). Sans confirmation à l'échéance, elle dit qu'elle n'a pas pu confirmer et propose de vérifier dans l'agent. Le navigateur interroge le serveur toutes les deux secondes, puis revient automatiquement au client OAuth d'origine. Le téléphone n'ouvre pas le callback de l'ordinateur. Sur iOS, « Ajouter à Claude » ouvre un navigateur intégré : l'approbation se présente par-dessus lui, sans le fermer, et « Changer de compte » s'y fait sur place (#335). Pour les retours loopback, conserver l'indication de la page actuelle sur la machine du récepteur et la limite de 285 secondes. Un navigateur distant de type Dots reste soumis à cette contrainte, même avec l'approbation dans l'app.

## 2. Liens et QR

- QR : URL HTTPS `https://parcourses.hadrien.eu/p/#<claim_secret>.<code>` avec chemin exact `/p/` dans les associations iOS/Android, sur le modèle de `/i/`. La page statique contient l'aide d'ouverture de l'app et le code court si celle-ci n'est pas installée. Les secrets restent dans le fragment et ne sont pas transmis à Pages.
- Bouton web : `parcourses://oauth-pairing#<claim_secret>.<code>` (hôte dédié, même schéma que les invitations). Lien HTTPS associé utilisable depuis l'appareil photo et les autres apps. Vérifier les comportements Safari et Custom Tabs en recette, y compris les fenêtres d'authentification intégrées. Le code court fournit un repli accessible.
- Génération locale du QR dans la page, avec bibliothèque minimale et version figée, code et licence vérifiés. Aucune image QR produite par un service distant. Les deux chaînes sont validées strictement et ne sont jamais journalisées. Le QR reste accompagné du code textuel et du bouton.
- Proposition initiale : appareil photo système pour scanner le QR et saisie native du code court. Un scanner interne introduirait la permission caméra et une nouvelle dépendance Android. Voir décision D1.

## 3. Contrat et stockage

Nouvelle Edge Function `oauth-pairing`, avec `verify_jwt = false` pour les appels de navigateur sans session. Les actions de l'app exigent un JWT utilisateur vérifié auprès d'Auth. Le secret de service reste dans l'Edge Function. Les routes et corps sont strictement validés, limités en taille, et les réponses sont `Cache-Control: no-store`. CORS limité à l'origine officielle du site (et développement local explicite). Aucune auth utilisateur déduite d'un champ de requête.

Table privée `menus.oauth_pairings` : `id`, `authorization_id` unique parmi les demandes actives, `poll_hash`, `claim_hash`, `code_hash`, `created_at`, `expires_at`, `state`, `claimed_user_id`, `claim_attempt_id`, `decision_request_id`, `client_id`, `redirect_host`, `issuance_ciphertext`, `redirect_ciphertext`, `delivered_at`. Champs d'identité ajoutés seulement après vérification par Auth. Les valeurs opaques `poll_secret` et `claim_secret` sont générées avec 32 octets aléatoires indépendants ; le navigateur possède les deux, l'app reçoit seulement le secret de prise en charge. Le code court utilise 8 caractères Crockford base32 (4 + 4, sans ambiguïtés). Stocker uniquement les empreintes des secrets et un HMAC serveur du code court. Une contrainte d'unicité sur les codes actifs, avec tirage de nouveau en cas de collision, évite l'ambiguïté. Le code est normalisé sans espace ni tiret et en majuscules. Le navigateur tire le secret de polling avant `start` et le conserve dans son onglet. Le serveur tire le secret de prise en charge et le code ; le paquet d’émission est chiffré temporairement (`issuance_ciphertext`) pour qu’un `start` rejoué avec le même identifiant et secret de polling retrouve exactement ces valeurs. Il est effacé dès confirmation de réception, prise en charge, annulation ou expiration.

RLS activée, aucune politique publique. Les opérations SQL privées passent par des RPC explicitement accordées au rôle de service seulement, avec privilèges retirés à `public`, `anon`, `authenticated`, `menu_agent`. Pas de clé de service en app ni sur le site. Les RPC mutantes contrôlent l'état et l'expiration dans la même transaction, sous verrou de ligne. L'Edge Function vérifie le compte (e-mail confirmé, actif, session applicative, pas un JWT d'agent) avant tout appel privilégié. Le rôle service ne reçoit jamais une identité déduite de données fournies par le client.

| Action | Authentification | Résultat |
| --- | --- | --- |
| `start` | clé publique + `authorization_id` syntaxiquement valide + identifiant idempotent et secret navigateur | identifiant jumelage, code court, secret de prise en charge, échéance |
| `poll` | identifiant + secret de navigateur | attente, expirée, refusée, ou résultat OAuth uniquement pour le navigateur associé |
| `cancel` | identifiant + secret de navigateur | annule une attente avant décision, ou signale qu'une décision a déjà été engagée |
| `claim` | session app + secret QR ou code court | réservation au compte et à une tentative, infos du client récupérées d'Auth |
| `release` | session app + identifiant de tentative | libère une réservation sans accord ni refus, si encore en attente |
| `decide` | session app + tentative + identifiant idempotent + calendriers/droits pour accord | décision, état et message natif ; jamais l'URL de retour dans la réponse à l'app |

TTL maximum 5 minutes côté serveur, raccourci à 285 secondes pour le loopback. Avant identification, appliquer la limite conservatrice de 285 secondes à toutes les demandes. Le serveur fixe l'échéance au premier `start`, ne la prolonge ni sur un rechargement ni sur un nouveau tirage. Vérifier en prototype si la date native de création/expiration de la demande d'Auth peut imposer une échéance plus courte. Le navigateur conserve les secrets et code uniquement dans `sessionStorage` de son onglet pour résister au rechargement, les efface à l'expiration ou au retour. Aucune session utilisateur persistante supplémentaire. Si `sessionStorage` est indisponible, la mémoire de l’onglet suffit pour une tentative sans rechargement. Le nettoyage périodique efface les demandes périmées, les URL de retour et les compteurs arrivés à échéance.

## 4. Décision, concurrence et reprise

États : `pending → claimed → deciding → approved/denied → delivered`, avec `cancelled/expired` terminales. Une seule tentative peut décider. Les transitions sont comparées et atomiques ; deux téléphones ne peuvent pas autoriser simultanément. `release` ne fonctionne qu'avant `deciding`. La page ne peut basculer vers le code e-mail pendant `deciding` ; elle attend le résultat ou l'expiration. Si création indisponible avant une prise en charge, afficher le chemin e-mail et permettre de réessayer.

`claim` appelle Auth avec le JWT de l'app : `GET /auth/v1/oauth/authorizations/{id}`. Le nom, le client, le redirect_uri et les scopes viennent d'Auth. Vérifier à nouveau ces informations lors de la décision. Les calendriers viennent du point d'entrée `menus_execute('calendars_list')`. Le serveur revalide chaque droit et la session avant l'accord, y compris si un membre a été retiré pendant l'affichage.

Le point critique est la séparation entre transaction PostgreSQL et requête HTTP à Auth. Pour une nouvelle approbation, obtenir l'URL de retour de Supabase Auth **avant** de créer ou remplacer les droits `menus.agent_grants`, puis effectuer dans une même transaction le changement de droits et la publication du résultat chiffré. L'URL reste côté serveur jusqu'à cette transaction. Ainsi, un échec d'Auth ne crée pas de nouveaux droits. Réutiliser la vérification des calendriers et la logique de remplacement des droits existante (`menus.run` / `agent_grant`) dans une transaction contrôlée par le serveur. Le RPC doit authentifier l'appel de service, revérifier compte, session, droits, état et identifiants avant de changer les grants. Aucun nouveau jeton OAuth ne sert d'identité à l'app.

Refus : appeler Auth `…/consent` avec `deny`, publier uniquement le retour d'erreur confirmé par Auth. Aucun grant n'est créé ou remplacé pour un refus.

Supabase peut répondre à `getAuthorizationDetails` avec une `redirect_url` lorsque le client a déjà été autorisé. Ce comportement existe aussi sur la page web. Le prototype doit distinguer ce cas d'une nouvelle demande, vérifier qu'il est associé au compte et au client attendus et conserver les grants existants. L'app affiche « Agent déjà autorisé » avec le compte et l'identité vérifiés et confirme le retour. Le résultat ne permet pas de déduire qu'une nouvelle sélection de calendriers a été approuvée. Si les informations de client ne peuvent pas être obtenues de manière fiable, utiliser le parcours web existant. Ne pas inventer un client depuis un nom ou une URL fournis par la page.

Récupération obligatoire à prouver sur Supabase local avant implémentation complète : coupure entre `approve` Auth et la transaction finale. Si Auth permet de relire la même URL, reprendre la tentative idempotente et publier après les contrôles. Sinon, échec fermé : pas de modification des grants, pas d'URL envoyée, demande à recommencer. Un `decide` rejoué ne rappelle jamais Auth avec une décision différente. Considérer le renouvellement de session et la révocation d'un compte pendant cette fenêtre.

Le `redirect_url` contient un code OAuth et un état. Le stocker chiffré (AES-GCM avec secret de fonction distinct, nonce unique), jamais dans les journaux, les payloads d'erreur ni les paramètres d'URL des routes de pairing. L'Edge Function contrôle qu'il correspond au callback Auth vérifié (schéma, hôte, port, chemin), et applique la politique HTTPS / loopback déjà utilisée par la page. Pour le `poll`, permettre une courte répétition idempotente au même détenteur du secret si la première réponse réseau a été perdue. Accuser réception en best effort avant la navigation, sans retarder le callback. Effacer sur cet accusé ou à l'échéance, puis toute répétition est refusée. Le code OAuth est lui-même à usage unique et lié à PKCE. Pas de résultats réutilisables par un autre navigateur.

## 5. Sécurité et limites

- Code court uniquement utilisable par un compte e-mail authentifié. 5 échecs par compte dans une fenêtre de 5 minutes, plafond de débit par IP vérifiée et global pour l'ensemble des codes. Les compteurs, atomiques et indépendants de l'existence d'un code, enregistrent aussi les codes inconnus. Réponses uniformes pour inconnu, expiré et déjà pris par un autre compte. Ne pas verrouiller une demande légitime depuis un autre compte sur une simple tentative erronée.
- `start` public limité en débit (IP issue de l'infrastructure de confiance, pas en-tête arbitraire), nombre d'attentes par IP et plafond global. Pas d'allocations non bornées sur des `authorization_id` arbitraires. Pas d'énumération ni de détails Auth avant connexion. `poll` limité à un rythme voisin de 2 secondes par demande. Limiter par taille et état avant requête réseau. Ajuster les seuils en recette en tenant compte des réseaux partagés.
- Hameçonnage inter-appareils : l'app affiche l'identité réelle, le compte, l'hôte, le code et demande de confirmer une connexion initiée soi-même. Ne pas présenter le QR/code comme une connexion au compte sans consentement. Les informations Auth et le grant final sont liés à la même demande, la même session et le même compte. Le calendrier unique reste précoché en lecture seule selon la décision du 18 décembre.
- Pas de demande intrusive de permissions : caméra système au départ, saisie du code accessible ; alternatives en cas d'app non installée, de compte anonyme, de refus et d'expiration. Les protections anti-abus et la confirmation explicite restent présentes pour tous les modes.
- Le chemin e-mail existant reste utilisable si l'Edge Function de jumelage n'est pas encore déployée. Déployer la migration et l'Edge Function avec accord avant de publier les apps et la page, et vérifier la compatibilité page nouvelle/ancien backend et page ancienne/backend nouveau. Versionner ensemble les scripts comme au lot 1.

## 6. Vérifications et découpage

1. Prototype exclusivement local : vrai client DCR/PKCE, demandes Auth, détails depuis une session app, accord/refus, cas déjà consenti, reprise après perte de réponse, retour loopback. Confirmation des champs et délais d'Auth et de l'ordre des grants. Ce prototype détermine la reprise exacte du §4 avant code applicatif. Sources : [flux OAuth Supabase](https://supabase.com/docs/guides/auth/oauth-server/oauth-flows), [détails de la demande](https://supabase.com/docs/reference/javascript/oauth-server-getauthorizationdetails), [authentification des Edge Functions](https://supabase.com/docs/guides/functions/auth).
2. Migration, RPC privées et Edge Function : pgTAP (secrets séparés, accès, droits, codes erronés, concurrence, expiration, refus, idempotence, nettoyage) ; tests Deno des erreurs et de la récupération et E2E OAuth/PKCE isolé. Lint, advisors et types générés.
3. Page OAuth : QR local, code court, polling et bascule e-mail. Tests de page pour clavier/lecteur d'écran, erreurs, délais, double clic, rechargement, réponses obsolètes, récupération de poll, et script ancien/nouveau en cache.
4. iOS et Android : entrée commune dans la feuille d'agents, liens, état de consentement et refus, reprise de compte, droits lecture/écriture et état final. Vecteurs partagés de normalisation des codes/liens et des états. Tests des deux parcours, `SYNC.md`. Recette sur téléphone et ordinateur, y compris app installée/non installée et fenêtres OAuth des clients.
5. Une PR de lot 2 après validation du design. La branche part de `main`, qui contient déjà le lot 3 (même feuille des agents). Aucun déploiement ni publication sans accord explicite.

## 7. Décisions produit proposées

- **D1 — Scan :** caméra système via lien associé et saisie manuelle dans Parcourses au premier passage (recommandé). Alternative : scanner intégré aux deux apps dès le premier passage, qui ajoute les permissions et la dépendance de lecture QR Android.
- **D2 — Session web existante :** garder le consentement web direct quand une session valide est déjà reprise (recommandé). Alternative : demander une approbation native même dans ce cas, au prix d'une action supplémentaire. L'e-mail reste le secours validé dans les deux cas.
- **D3 — Compte de l'app :** afficher le compte connecté et proposer « Changer de compte » via le parcours de compte existant, en conservant la demande tant qu'elle n'a pas expiré (recommandé). L'app ne doit jamais changer de compte automatiquement pour un QR.

Les choix de sécurité du §4 doivent être confirmés en prototype technique. Les durées, le nombre de caractères du code et les règles de lecture/écriture reprennent la direction déjà validée.

## 8. Écarts retenus à l'implémentation

Constatés sur le serveur OAuth local de Supabase Auth, puis appliqués :

- Une autorisation expire après **3 minutes** en local : la demande expire au plus tôt de l'échéance d'Auth et de 285 s.
- Le premier compte qui lit les détails d'une autorisation la lie à lui. La **prise en charge n'appelle donc pas Auth** : nom du client, retour et portées sont lus dans les tables `auth` par SQL, et Auth n'est appelé qu'à la décision. « Changer de compte » reste possible, et un client déjà consenti n'est jamais terminé par un simple scan.
- L'adresse de retour ne se relit pas après approbation : échec fermé, à relancer depuis l'agent.
- Secrets de prise en charge et code **dérivés par HMAC** de la demande : pas de `issuance_ciphertext`, un `start` rejoué retrouve les mêmes valeurs.
- Colonnes : un `attempt_id` remplace `claim_attempt_id` et `decision_request_id` ; pas de `delivered_at` (état `delivered`).
- Pas de compteur de débit pour l'interrogation de l'état par la page (`poll`).
- La réponse de `claim` ne rend pas le code : l'app affiche celui du lien ou celui saisi.
- L'app affiche la décision **rendue par le serveur** (`state`), pas celle demandée : après une réponse perdue, la première décision l'emporte.
- Action `status` (#335), en plus du tableau du §3 : session app + `attempt_id`, rend l'état seul (`oauth_pairing_status`). L'app n'annonce « connecté » qu'à `delivered`. Une seule réponse, `not_found`, pour une tentative inconnue, expirée, rendue ou prise par un autre compte ; 60 lectures par minute et par compte. Sans `delivered` à l'échéance, l'app dit qu'elle n'a pas pu confirmer, jamais que la connexion a échoué. `status` ne rend `delivered` que si l'agent est connecté : sa demande d'autorisation a disparu d'Auth (code échangé) et une session de ce compte pour ce client s'est ouverte depuis le début du jumelage. L'accusé de réception de la page n'y suffit pas et n'est pas nécessaire. Un refus rend `denied`. Ancien serveur : `invalid_request`, l'app s'en tient à « Accord enregistré ».
- La lecture des recettes favorites (#235) ne se choisit pas : tout agent connecté lit les favoris du compte (#320).

- Risque résiduel : l’auteur d’une demande peut envoyer son lien de jumelage à quelqu’un et recevoir le retour dans son propre navigateur, ce que la liaison de session du client empêche d’ordinaire sur la voie web. Seules protections : l’écran de l’app (client, hôte, code, confirmation) et la consigne « Si quelqu’un vous a envoyé ce lien ou ce code, refusez. ».

## 9. Déploiement

Migration `20261220100001_oauth_pairings.sql`, puis fonction `oauth-pairing` avec le nouveau secret `OAUTH_PAIRING_SECRET` (origine par défaut : `https://parcourses.hadrien.eu`), avant les apps. Sans la fonction, la page `/oauth/` garde le code par e-mail sans rien signaler. À vérifier en recette sur le serveur hébergé : la décision de consentement depuis la fonction, sans en-tête `Origin`.

Si `20261220140001_recipe_favorites.sql` (#235) est déjà appliquée, `supabase db push` demande `--include-all` pour cette migration plus ancienne ; les deux ne redéfinissent aucun objet commun. Celle de #235 est requise : `finish` appelle `menus.dispatch`.
