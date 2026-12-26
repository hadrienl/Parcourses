# Projet Supabase hébergé : ce que `config.toml` n'applique pas

`supabase/config.toml` ne règle que la pile **locale** (`supabase start`). Sur le projet hébergé, les migrations passent
par `supabase db push`, mais **l'Auth, les modèles d'e-mail et les hooks ne suivent pas** : ils se règlent par l'API de
gestion ou par le tableau de bord. Si on l'oublie, l'hébergé garde ses valeurs par défaut. C'est ce qui s'est passé
pour #87 : un lien magique vers `localhost` au lieu du code, un code à 8 chiffres au lieu de 6, et aucun hook
`before_user_created`.

## Après une modification de l'Auth, lancer `scripts/hosted-auth-config.py`

Cela concerne toute modification de `[auth…]` dans `supabase/config.toml`, et de `supabase/templates/`. Il faut Python
3.11 ou plus (`tomllib`) ; le `/usr/bin/python3` de macOS est trop ancien.

```sh
export SUPABASE_ACCESS_TOKEN=…   # https://supabase.com/dashboard/account/tokens, jamais commité
export SUPABASE_PROJECT_REF=…

scripts/hosted-auth-config.py            # --check : compare l'hébergé au dépôt, n'écrit rien (sortie 1 si écart)
scripts/hosted-auth-config.py --apply    # pousse les seuls écarts, groupe par groupe, puis relit
scripts/hosted-auth-config.py --plan     # réglages voulus, sans réseau
```

Le script est idempotent : un second `--apply` ne pousse rien. Il travaille en **trois groupes**, chacun par son propre
`PATCH` :

1. **auth**, toujours poussé. C'est la liste blanche `PUSHED` du script :

   | Hébergé (API de gestion) | Dépôt (`config.toml`) |
   | --- | --- |
   | `mailer_otp_length`, `mailer_otp_exp` | `auth.email.otp_length`, `auth.email.otp_expiry` |
   | `hook_before_user_created_enabled`, `hook_before_user_created_uri` | `auth.hook.before_user_created` |
   | `external_email_enabled`, `disable_signup`, `external_anonymous_users_enabled` | `auth.email.enable_signup`, `auth.enable_signup` (inversé), `auth.enable_anonymous_sign_ins` |
   | `mailer_autoconfirm`, `mailer_secure_email_change_enabled` | `auth.email.enable_confirmations` (inversé), `auth.email.double_confirm_changes` |

2. **smtp**, seulement si les variables `SMTP_*` sont définies (voir plus bas).
3. **templates** : les objets et les modèles `magic_link`, `confirmation`, `email_change` et `recovery`
   (`auth.email.template.*`, `supabase/templates/code.html`).

   **L'hébergé les refuse sans SMTP personnalisé** : `400 entitlement_required, feature auth.email_templates`, « configure
   a custom SMTP provider ». Sans SMTP, `--apply` pousse quand même le groupe auth, laisse les modèles en attente, le dit,
   et sort en **3**. Le hook et la longueur du code sont actifs dès le groupe auth, mais **les modèles par défaut ne
   portent qu'un lien** (`{{ .ConfirmationURL }}` : `https://<ref>.supabase.co/auth/v1/verify…`, qui redirige vers
   `site_url`) et pas le code : la connexion par code des apps ne
   marche sur l'hébergé qu'une fois les modèles poussés, donc avec un SMTP personnalisé.

Codes de sortie :

- 0 : à jour, ou appliqué et relu conforme ;
- 1 : écarts en `--check`, ou relecture non conforme ;
- 2 : erreur d'usage ou d'API (relancer : un `PATCH` a pu passer avant l'erreur) ;
- 3 : appliqué, sauf les modèles, qui attendent un SMTP (en `--check` aussi, quand seuls les modèles diffèrent et
  qu'aucun SMTP n'est configuré ni fourni).

### SMTP personnalisé

Le SMTP ne vient **que de l'environnement**, jamais de `config.toml`. Les valeurs ne sont jamais affichées. Pour un
écart, seuls les noms des champs sont montrés, et les messages d'erreur de l'API sont nettoyés du jeton et des
secrets. Le mot de passe n'est jamais relu ni comparé : il est envoyé quand le SMTP est absent de l'hébergé ou quand
un autre champ change, ou sur demande avec `--rotate-smtp-pass`.

| Variable | Brevo (proposé) | Resend |
| --- | --- | --- |
| `SMTP_HOST` | `smtp-relay.brevo.com` | `smtp.resend.com` |
| `SMTP_PORT` | `587` | `465` |
| `SMTP_USER` | identifiant SMTP du compte Brevo | `resend` |
| `SMTP_PASS` | clé SMTP Brevo | clé d'API Resend |
| `SMTP_ADMIN_EMAIL` | adresse d'expédition, d'un domaine vérifié chez le fournisseur | idem |
| `SMTP_SENDER_NAME` | facultatif, `Parcourses` par défaut (`auth.email.smtp.sender_name`) | idem |

```sh
SMTP_HOST=smtp-relay.brevo.com SMTP_PORT=587 SMTP_USER=… SMTP_PASS=… SMTP_ADMIN_EMAIL=… \
  scripts/hosted-auth-config.py --apply
```

Pour passer d'un fournisseur à l'autre, il suffit de relancer `--apply` avec les nouvelles variables. Les variables
incomplètes sont refusées : le script nomme celles qui manquent.

**Jamais poussés** :

- `site_url` et les URL de redirection : celles du dépôt visent `127.0.0.1` ;
- le SMTP de `config.toml` : désactivé en local ; seul son `sender_name` sert de valeur par défaut à `SMTP_SENDER_NAME` ;
- les limites de débit et `max_frequency` : valeurs de test locales, plus permissives.

Les tests du script tournent en CI (`supabase`), sans réseau : `python3 scripts/test_hosted_auth_config.py`.

## Ordre de mise en production

1. `supabase db push` : les migrations, dont la fonction du hook (`accounts.before_user_created`), qui doit exister
   avant que le hook soit activé.
2. `scripts/hosted-auth-config.py --apply` : le groupe auth (longueur et durée du code, hook), même sans SMTP
   (sortie 3). À ce stade, les e-mails portent encore le lien par défaut et pas le code.
3. SMTP : créer le compte chez le fournisseur et vérifier le domaine d'expédition, puis relancer `--apply` avec les
   variables `SMTP_*`. Le script pousse alors le SMTP, puis les modèles. Sans SMTP personnalisé, l'hébergé n'envoie
   qu'aux membres de l'organisation, avec un quota très bas.
4. Edge Functions : `supabase functions deploy send-invitation`, avec ses secrets (`RESEND_API_KEY`,
   `INVITATION_FROM`, et plus tard `INVITATION_BASE_URL`). Avec Brevo, la fonction n'a pas encore de chemin d'envoi :
   elle répond `sent = false`, et l'app propose « Copier le lien ».
   Puis `supabase functions deploy notify-inactive-accounts` et ses secrets, et les deux secrets de Vault : voir
   « Purge des comptes e-mail inactifs » plus bas.
   Puis `supabase functions deploy attest-device`, avec ses secrets quand Apple et Google sont réglés : voir « Preuve
   d'appareil » plus bas. Sans secrets, elle répond `not_configured`, et rien ne change.
   Puis `supabase functions deploy review-sign-in --use-api`, et le compte de revue des stores : voir « Compte de
   revue des stores » plus bas. Sans secret, la fonction refuse tout, et rien ne change.
5. Vérifier :
   - `scripts/hosted-auth-config.py` doit répondre « à jour ». La relecture porte sur la configuration enregistrée,
     et l'Auth redémarre ensuite en quelques instants.
   - Lier une adresse à un compte anonyme depuis l'app (« Se connecter ») : l'e-mail doit porter un code à 6 chiffres.
     Une connexion directe avec une adresse inconnue est refusée par le hook `before_user_created` : c'est voulu.

## Suppression d'un compte sur demande (page `/supprimer-mes-donnees/`)

La page web promet de supprimer, sur demande par e-mail, le compte e-mail d'une personne qui n'a plus l'app. La
procédure :

1. Vérifier que la demande vient bien de l'adresse du compte : répondre à cette adresse et attendre la confirmation.
   Une demande venue d'une autre adresse ne suffit pas.
2. Retrouver le compte : `select id from auth.users where email = '<adresse en minuscules>';` (éditeur SQL du projet).
3. Supprimer : `select accounts.delete_account('<id>');`.
   - La fonction fait exactement ce que fait « Supprimer mes données » dans l'app (`delete_my_account`) : les listes
     partagées passent à l'éditeur le plus ancien, sinon au lecteur le plus ancien, et le journal d'authentification
     est effacé.
   - Elle est réservée au rôle `postgres`.
   - **Ne pas supprimer l'utilisateur depuis le tableau de bord** : ses listes partagées seraient effacées au lieu
     d'être confiées à un membre, et son journal resterait.
4. Confirmer la suppression par e-mail, dans les 30 jours suivant la demande.

Un compte anonyme ne peut pas être retrouvé sans l'app. La purge des comptes inactifs le supprime après 365 jours.

## Purge des comptes e-mail inactifs (#114)

Un compte e-mail inactif depuis 3 ans est supprimé, après un e-mail de prévenance envoyé au moins 30 jours avant
(`…_inactive_email_accounts.sql`). Le job pg_cron `accounts-inactivity` (05:23 UTC) fait les suppressions dues, puis
appelle l'Edge Function `notify-inactive-accounts` par `pg_net`. La fonction envoie les prévenances par Resend.

Sans les secrets ci-dessous, les suppressions tournent quand même, mais aucune prévenance ne part. Aucun compte n'est
alors supprimé : la suppression exige une prévenance envoyée.

1. **Migration.** `supabase db push`. Elle active l'extension `pg_net` et planifie le job.
2. **Secret partagé.** Le générer une fois, par exemple avec `openssl rand -hex 32`, et le garder hors du dépôt.
3. **Edge Function.**

   ```sh
   supabase secrets set INACTIVITY_NOTICE_SECRET=<secret partagé>
   supabase functions deploy notify-inactive-accounts --use-api
   ```

   - La fonction réutilise `RESEND_API_KEY` et `INVITATION_FROM` (`Parcourses <noreply@parcourses.hadrien.eu>`), déjà
     posés pour `send-invitation`.
   - `SUPABASE_URL` et la clé secrète sont fournis par la plateforme. La fonction lit d'abord `SUPABASE_SECRET_KEYS`
     (`default`), puis la clé historique `SUPABASE_SERVICE_ROLE_KEY` : elle continue de marcher quand les clés
     historiques sont coupées (fin 2026). `send-invitation` fait de même avec `SUPABASE_PUBLISHABLE_KEYS`
     (`functions/_shared/keys.ts`).
   - `verify_jwt = false` vient de `config.toml` : pg_cron n'envoie pas de JWT, et le secret partagé est le seul accès.
   - `send-invitation` importe désormais `functions/_shared/`. La redéployer avec `scripts/deploy-send-invitation.sh`
     (`--use-api`, qui suit les imports relatifs). Le 405 au GET que le script vérifie prouve que la fonction démarre,
     donc que `_shared` a été empaqueté. Faire ensuite une invitation depuis l'app.
4. **Vault.** Dans l'éditeur SQL du projet :

   ```sql
   select vault.create_secret('https://<ref>.supabase.co/functions/v1/notify-inactive-accounts', 'inactivity_notice_url');
   select vault.create_secret('<secret partagé>', 'inactivity_notice_secret');
   ```

   Pour changer le secret : `vault.update_secret` sur la ligne existante, puis `supabase secrets set` avec la même
   valeur.
5. **Vérifier.**
   - Lancer `select accounts.request_inactivity_notices();`. Il doit répondre `true`.
   - Une minute plus tard, `select status_code, content from net._http_response order by created desc limit 1;`
     doit donner `200` et `{"sent":0,"failed":0}` tant qu'aucun compte n'a 35 mois.
   - Un `401` signale un secret différent entre Vault et la fonction. Un `500` (`misconfigured`) signale un secret
     manquant côté fonction.

Fonctionnement, pour le suivi :

- **Prévenance.** Un compte est prévenu à 35 mois d'inactivité. Sa date de suppression est le lendemain, à minuit
  (heure de Paris), de la plus tardive de deux dates : 3 ans d'inactivité, ou 30 jours après l'envoi.
  L'e-mail donne cette date.
- **Envoi refusé.** Si Resend refuse ou si le réseau échoue, la prévenance n'est pas confirmée. Elle est retentée le
  lendemain, et la suppression attend. Une adresse qui rebondit après acceptation par Resend compte comme prévenue.
- **Annulation.** Toute activité après la prévenance l'annule : ouverture de l'app (jeton rafraîchi), connexion,
  liste ou article écrit, visite.
- **Journal.** Chaque passage écrit une ligne `graph.runs` (`kind = 'purge_accounts'`, `detail.scope = 'email'`). La
  ligne donne le nombre de comptes supprimés (`claimed`), de prévenances annulées (`skipped`) et d'échecs (`failed`).
  `detail.pending` compte les prévenances pas encore envoyées, et `detail.stalled` celles qui ont échoué au moins trois
  fois. Un `stalled` qui grandit signale une clé Resend révoquée ou une adresse toujours refusée : ces comptes sont
  gardés tant que la prévenance n'est pas partie. À surveiller :
  `select finished_at, claimed, skipped, failed, detail from graph.runs where detail ->> 'scope' = 'email' order by id desc limit 7;`.
- **État courant.** `select count(*) filter (where notified_at is null) as en_attente, count(*) filter (where
  notified_at is not null) as prevenus from accounts.inactivity_notices;`.

## Recalcul complet du graphe et purge (#29)

Rien à configurer : `supabase db push` crée la file `graph.rebuild_jobs` et les deux jobs pg_cron, `graph-rebuild`
(chaque minute, sans effet sans travail) et `graph-prune` (dimanche, 04:23 UTC). Aucun secret.

Vérifier après le déploiement :
`select jobname, schedule, active from cron.job where jobname like 'graph-%' order by jobname;` doit lister six jobs,
dont `graph-rebuild` (`* * * * *`) et `graph-prune` (`23 4 * * 0`).

**Recalculer le graphe** quand l'algorithme ou ses paramètres d'apprentissage changent :

1. Créer la nouvelle version, sans l'activer, après revue des vecteurs `shared/test-vectors/learn/` :
   ```sql
   insert into graph.algo_versions (version, server_params, device_params, note)
   select 3, server_params || '{"SKIP2_FACTOR": 0.4}', device_params, 'Pourquoi ce changement'
   from graph.active_version();
   ```
2. Lancer le recalcul : `select graph.start_rebuild(3);` (nombre de magasins mis en file). La version active continue
   de servir l'apprentissage pendant ce temps.
3. Suivre : `select status, count(*), max(attempts) from graph.rebuild_jobs group by status;`. Le job traite un
   magasin par minute. Le dernier travail active la version 3 (`select * from graph.active_version();`) et relance
   les magasins appris entre-temps avec l'ancienne version : ils repassent en `pending` puis en `done`.
4. Un travail `failed` (3 échecs, message dans `error`) bloque la bascule. Après correction :
   `update graph.rebuild_jobs set status = 'pending', attempts = 0 where status = 'failed';`.
5. Abandonner un recalcul :
   `delete from graph.rebuild_jobs where status <> 'done'; select graph.start_rebuild(<version active>);`. Les
   magasins déjà recalculés reviennent ainsi aux paramètres de la version active.

Le recalcul repart des visites présentes : les contributions des comptes supprimés quittent le graphe. Pendant le
rejeu d'un magasin, ses visites sont verrouillées. Une suppression de compte qui les touche échoue alors en `55P03`
au bout de 5 s, et l'app réessaie.

**Purge.** Chaque semaine, les arêtes et entrées dont le poids décru est sous 0,01 disparaissent. Le journal :
`select finished_at, claimed, skipped, detail from graph.runs where kind = 'prune' order by id desc limit 4;`
(`skipped` : magasins verrouillés, purgés la semaine suivante).

## Preuve d'appareil (#137)

L'Edge Function `attest-device` vérifie App Attest (iOS) et Play Integrity (Android), et marque le compte attesté
(`accounts.device_attestations`). Conception et règle : `docs/data-model.md`, « Preuve d'appareil ».

**Sans réglage, rien ne change.** Tant que les secrets d'une plateforme manquent, la fonction répond
`not_configured` pour elle, et les apps réessaient le lendemain. Tant que l'interrupteur `accounts.attestation_policy`
est faux, la base garde la règle de #47 : personne n'est pénalisé.

### 1. Apple (App Attest)

1. **Apple Developer**, Certificates, Identifiers & Profiles, Identifiers, `app.parcourses` : cocher **App Attest**.
   Avec la signature automatique, Xcode peut le faire au premier build qui porte l'entitlement.
2. **Entitlement** dans `ios/project.yml`. Le dépôt ne l'ajoute pas : un profil sans la capacité ferait échouer la
   signature. À ajouter à `targets.Parcourses.entitlements.properties` :

   ```yaml
   # App Attest (#137) : environnement de développement en Debug, de production en Release.
   com.apple.developer.devicecheck.appattest-environment: $(APP_ATTEST_ENVIRONMENT)
   ```

   Puis `APP_ATTEST_ENVIRONMENT = development` dans `ios/Config/Debug.xcconfig`, `APP_ATTEST_ENVIRONMENT = production`
   dans `ios/Config/Release.xcconfig`, et `xcodegen generate`. Sans l'entitlement, un build de développement utilise
   déjà l'environnement de développement. TestFlight et l'App Store utilisent toujours la production.
3. L'identifiant d'app vérifié par le serveur est `<TEAMID>.<bundle id>`, soit `<TEAMID>.app.parcourses`. Le Team ID
   est celui de `DEVELOPMENT_TEAM`.

### 2. Google (Play Integrity)

1. **Play Console**, app `eu.hadrien.parcourses`, Tester et publier, Intégrité de l'app, API Play Integrity : **associer un
   projet Google Cloud**, existant ou nouveau.
2. **Google Cloud**, dans ce projet : activer l'API **Google Play Integrity API**.
3. **Compte de service** dans ce même projet (IAM, Comptes de service), par exemple `parcourses-integrity`. Aucun rôle
   n'est demandé par la documentation de Google ; si la fonction journalise `decode 403`, vérifier que le compte
   est bien dans le projet associé. Créer une **clé JSON** et la garder hors du dépôt. Une règle d'organisation peut interdire les
   clés : il faut alors la lever pour ce projet.
4. Les verdicts exigés sont ceux par défaut (`PLAY_RECOGNIZED`, `MEETS_DEVICE_INTEGRITY`). Il n'y a rien à activer de
   plus, en particulier pas les `environmentDetails`.

Un build Debug installé depuis Android Studio n'est pas reconnu par Play (`UNRECOGNIZED_VERSION`) : il est refusé, et
c'est voulu. Pour tester, passer par un test interne de la Play Console.

### 3. Secrets et déploiement

```sh
supabase secrets set APP_ATTEST_APP_IDS=<TEAMID>.app.parcourses
# Facultatif, pour tester les builds Debug sur l'hébergé (attestations de l'environnement de développement) :
supabase secrets set APP_ATTEST_ALLOW_DEVELOPMENT=true
supabase secrets set PLAY_INTEGRITY_PACKAGE_NAME=eu.hadrien.parcourses
supabase secrets set PLAY_INTEGRITY_SERVICE_ACCOUNT="$(cat chemin/vers/cle-compte-de-service.json)"
supabase functions deploy attest-device --use-api
```

- `APP_ATTEST_APP_IDS` accepte plusieurs identifiants, séparés par des virgules.
- `APP_ATTEST_ALLOW_DEVELOPMENT` : une attestation de développement exige une app signée par notre équipe, le risque
  est faible. À retirer une fois les essais faits (`supabase secrets unset APP_ATTEST_ALLOW_DEVELOPMENT`).
- La fonction réutilise `SUPABASE_URL` et les clés fournies par la plateforme (`functions/_shared/keys.ts`).
  `verify_jwt = false` vient de `config.toml` : le JWT est vérifié par l'Auth.
- Les refus sont journalisés avec leur seule raison (`attest-device: ios rejected (nonce)`), sans identifiant.

**Vérifier :**
- Un `GET` sur la fonction doit répondre `405`.
- Une fois les apps publiées : `select platform, count(*) from accounts.device_attestations group by platform;`.
- `select jobname, schedule from cron.job where jobname = 'accounts-attestation-challenges-purge';` doit donner
  `27 4 * * *`.

### 4. Activer l'exigence, le moment venu

Quand les versions avec attestation sont publiées sur les deux plateformes et que les comptes actifs ont eu le temps
de s'attester (quelques semaines), mesurer la part de comptes anonymes actifs attestés :

```sql
select count(*) filter (where a.user_id is not null) as attestes, count(*) as anonymes_actifs
from auth.users as u
left join accounts.device_attestations as a on a.user_id = u.id
where u.is_anonymous and accounts.last_activity(u.id) > now() - interval '30 days';
```

Puis activer : `update accounts.attestation_policy set required = true, updated_at = now() where id;`. Revenir en arrière avec
`required = false`. Un compte anonyme non attesté garde alors toutes ses fonctions : il perd seulement son vote pour la
publication d'un produit et garde le quota réduit d'un compte récent (100 par jour).

## Compte de revue des stores (#149)

Les relecteurs d'Apple (TestFlight externe, App Store) et de Google (Play Console) se connectent avec une adresse et un
code fixes, qui n'expirent pas :

- l'adresse est `revue-<suffixe aléatoire>@parcourses.hadrien.eu`. Les apps ne connaissent que cette forme
  (`ReviewAccount.matches`), pas le suffixe, qui n'est que dans la base et les consoles des stores ;
- le code de 6 chiffres est gardé dans le secret `REVIEW_SIGN_IN_CODE`.

Pour une adresse de cette forme, l'app n'envoie aucun e-mail : elle passe directement à l'écran du code et le vérifie
auprès de l'Edge Function `review-sign-in`. Conception : `docs/data-model.md`, « Compte de revue des stores ».

Trois verrous, tous nécessaires pour qu'une connexion passe : le secret posé, l'interrupteur
`accounts.review_access.enabled` à vrai, et les comptes réglés. **Ne jamais mettre le code ni l'adresse dans le
dépôt**, ni dans un ticket : seulement dans les secrets Supabase, la base et les consoles des stores.

**Prérequis** : aucune boîte ne doit recevoir le courrier de `revue-…@parcourses.hadrien.eu` ni de
`demo-…@parcourses.hadrien.eu`. Pas de redirection attrape-tout sur le domaine : sinon, un code GoTrue demandé
directement à l'API (`/auth/v1/otp`) ouvrirait ces comptes sans passer par l'interrupteur.

### 1. Mise en place

1. `supabase db push` (migration `…_review_account.sql`).
2. Choisir le magasin connu : un magasin existant, de préférence avec un graphe publié, facile à trouver par la
   recherche. Par exemple :

   ```sql
   select s.id, s.name, s.address, a.contributors
   from public.stores as s join graph.snapshot_audience as a on a.store_id = s.id
   order by a.contributors desc limit 10;
   ```

3. Tirer les deux adresses, avec un suffixe aléatoire de 6 à 32 lettres minuscules ou chiffres :

   ```sh
   echo "revue-$(openssl rand -hex 6)@parcourses.hadrien.eu"
   echo "demo-$(openssl rand -hex 6)@parcourses.hadrien.eu"
   ```

4. Créer les comptes et les données de démonstration (éditeur SQL du projet, rôle `postgres`) :

   ```sql
   select accounts.setup_review_account('<adresse revue-…>', '<adresse demo-…>', '<id du magasin>');
   ```

   La réponse donne les deux comptes et le nom du magasin, à reporter dans les textes des consoles. Les comptes sont
   créés directement dans `auth.users`, confirmés, **sans mot de passe**, car le hook `before_user_created` refuserait
   toute autre création. La fonction refuse une adresse de revue d'une autre forme, et une adresse qui appartient déjà
   à un compte ordinaire.
5. Générer le code et le poser :

   ```sh
   code=$(python3 -c 'import secrets; print(secrets.randbelow(900000) + 100000)')
   supabase secrets set REVIEW_SIGN_IN_CODE="$code"
   supabase functions deploy review-sign-in --use-api
   echo "$code"   # à reporter dans la Play Console et App Store Connect
   ```

6. Activer : `update accounts.review_access set enabled = true, updated_at = now() where id;`.
7. Vérifier :
   - un `GET` sur la fonction répond `405` ;
   - dans l'app, se connecter avec l'adresse de revue et le code : les listes « Courses de la semaine » et « Apéro de
     samedi » apparaissent, partagées avec Camille ;
   - `select attempted_at, outcome from accounts.review_sign_in_log order by id desc limit 5;` montre `granted`.

### 2. Couper, changer le code

- **Couper** : `update accounts.review_access set enabled = false, updated_at = now() where id;`. Tout essai est
  refusé. Un trigger ferme aussi les sessions ouvertes des deux comptes : elles ne se rafraîchissent plus. Les jetons
  d'accès déjà émis restent valables jusqu'à leur échéance, une heure au plus. Retirer le secret
  (`supabase secrets unset REVIEW_SIGN_IN_CODE`) bloque les nouvelles connexions, mais ne ferme pas les sessions.
- **Changer le code** (code divulgué, fin d'une revue) :
  1. nouveau `supabase secrets set REVIEW_SIGN_IN_CODE=…` ;
  2. `select accounts.reset_review_account(p_code_rotated => true);`. Elle ferme les sessions et remet à zéro le
     journal, le compteur d'échecs et le verrou ;
  3. mettre à jour les consoles.

  Le compte n'a aucun mot de passe : un trigger l'empêche d'en recevoir un ou de changer d'adresse. La remise à zéro
  retire aussi les facteurs MFA et les identités autres que l'e-mail. Rien d'attaché au compte ne survit donc.

### 3. Remise à zéro des données

```sql
select accounts.reset_review_account();                        -- données, MFA, identités tierces, sessions fermées
select accounts.reset_review_account(false);                   -- idem, sessions gardées (revue en cours)
select accounts.reset_review_account(p_code_rotated => true);  -- après un changement de code seulement
```

La remise à zéro :

- recrée les comptes s'ils manquent ;
- efface les listes des deux comptes, leurs appartenances à d'autres listes et leurs visites ;
- recrée les deux listes ;
- efface tout ce que les deux comptes ont dans les menus (#158) et recrée « Menus du foyer », quatre recettes
  datées de J, J+1, J+3 et J+5 (UTC). L'app montre sept jours à partir d'aujourd'hui : la lancer juste avant une
  soumission, sans quoi le relecteur voit moins de plats ;
- ne touche pas à l'interrupteur.

À faire avant chaque soumission, quand une revue précédente a laissé des données. **Sans `p_code_rotated`, le journal,
le compteur d'échecs et le verrou sont gardés** : une remise à zéro ne rend pas d'essais à qui chercherait le code.

Le relecteur peut supprimer le compte (« Supprimer mes données », qu'Apple vérifie). Ses listes partent alors à
Camille, et le prochain accord recrée le compte et ses données. La revue suivante n'est pas bloquée.

### 4. Plafonds et verrou

- 5 échecs par heure glissante, 20 par 24 h : au-delà, tout essai est refusé, bon code compris, jusqu'à ce que la
  fenêtre passe ;
- 30 connexions accordées par 24 h : au-delà, tout essai est refusé ;
- **100 échecs depuis le dernier changement de code : verrou**, levé seulement par
  `accounts.reset_review_account(p_code_rotated => true)`, après un nouveau code. Un code de 6 chiffres a ainsi au
  plus 1 chance sur 9 000 d'être trouvé par code, et il faut d'abord connaître l'adresse.

Seuls les essais pour l'adresse réglée comptent. Comme le suffixe n'est pas dans les apps, un inconnu ne peut pas
épuiser les plafonds. Toutes les réponses de refus sont identiques (`400 invalid_code`). La raison est dans les
journaux de la fonction (`review-sign-in: refused (rate_limited)`), sans adresse ni code. Pour savoir où en est le
mécanisme :

```sql
select enabled, email, failures_since_reset, locked_at, reset_at from accounts.review_access;
select outcome, count(*) from accounts.review_sign_in_log
where attempted_at > now() - interval '24 hours' group by outcome;
```

Si l'adresse a fuité et que les plafonds sont épuisés : tirer une nouvelle adresse et un nouveau code (section 5).

### 5. Changer d'adresse

Une seule adresse à la fois. Supprimer d'abord les deux comptes, puis vider le réglage, puis relancer le réglage :

```sql
select accounts.delete_account(u.id) from auth.users as u
where u.id in (select user_id from accounts.review_access union select partner_id from accounts.review_access);
update accounts.review_access set enabled = false, email = null, partner_email = null where id;
select accounts.setup_review_account('<nouvelle adresse revue-…>', '<nouvelle adresse demo-…>', '<id du magasin>');
```

Les apps n'ont pas à changer, tant que la nouvelle adresse garde la forme `revue-<suffixe>@parcourses.hadrien.eu`.
Puis réactiver, et mettre à jour les consoles.

## Modération : signalements et blocages (#173)

Exigence App Store 1.2 : un contenu signalé est examiné **sous 24 h**. Les signalements arrivent dans un récapitulatif
horaire, à une adresse privée (secret `MODERATION_EMAIL_TO`), qui n'est écrite nulle part dans le dépôt. L'adresse
publique de contact (`parcourses@hadrien.eu`, dans les apps et sur le site) ne change pas.

### 1. Mise en place

**Dans cet ordre : migrations, puis fonctions.** Déployées avant `db push`, `send-invitation` et
`send-calendar-invitation` ne trouvent pas `invitation_mail_muted` et n'envoient plus aucune invitation (`sent = false`).

```sh
supabase db push                                   # migrations 20261208100000 à 20261208100005
openssl rand -hex 32                               # secret partagé du récapitulatif, noté pour les deux commandes
supabase secrets set MODERATION_EMAIL_TO='<adresse privée>' MODERATION_DIGEST_SECRET='<secret>'
supabase functions deploy report-content moderation-digest send-invitation send-calendar-invitation
```

Puis, dans l'éditeur SQL (Vault, comme pour `notify-inactive-accounts`) :

```sql
select vault.create_secret('https://<ref>.supabase.co/functions/v1/moderation-digest', 'moderation_digest_url');
select vault.create_secret('<secret>', 'moderation_digest_secret');
```

- Le job pg_cron `moderation-hourly` (minute 7 de chaque heure) appelle `moderation-digest` s'il y a un signalement
  à envoyer. Sans les deux secrets Vault, il n'appelle rien ; sans `MODERATION_EMAIL_TO` ou
  `MODERATION_DIGEST_SECRET`, la fonction refuse tout (401, comme un mauvais secret ; « configuration incomplète »
  dans ses journaux) : les signalements attendent, rien n'est perdu.
- `moderation-digest` réutilise `RESEND_API_KEY` et `INVITATION_FROM`. `report-content` n'envoie plus d'e-mail.
- `moderation-digest`, `send-invitation` et `send-calendar-invitation` lisent la clé de service
  (`SUPABASE_SECRET_KEYS`, sinon `SUPABASE_SERVICE_ROLE_KEY`), fournie d'office aux Edge Functions de l'hébergé. Sans
  elle, aucun e-mail d'invitation ne part (`sent = false`), et aucun récapitulatif.
- Vérifier après la mise en place : `select moderation.request_digest();` rend vrai s'il y a un signalement ouvert
  (l'e-mail arrive dans la minute), et `select * from net._http_response order by created desc limit 1;` montre la
  réponse de la fonction.
- Compte de revue : la migration ne touche pas aux données déjà en place. Lancer une fois
  `select accounts.reset_review_account(false);` pour créer l'invitation en attente de Camille (sa liste
  « Pique-nique », valable 30 jours, renouvelée à chaque remise à zéro).
- **Avant chaque soumission aux stores, et après chaque refus : `select accounts.reset_review_account(false);`.**
  « Signaler et bloquer » consomme la démonstration : l'invitation de Camille est refusée, et les deux listes ne sont
  plus partagées. Sans remise à zéro, le relecteur suivant n'a plus rien à signaler ni à bloquer. La remise à zéro
  n'est pas automatique à la connexion : elle effacerait le travail d'un relecteur qui se connecte sur un second
  appareil.

### 2. Traiter un signalement

Chaque récapitulatif « [Parcourses] Signalements : N nouveaux » donne, pour chaque signalement, son id, la photo du
contenu (nom, jusqu'à 50 libellés), les ids des comptes (jamais leurs adresses) et les commandes à lancer dans
l'éditeur SQL :

```sql
-- Signalements ouverts
select id, created_at, kind, target_id, reported_user_id, snapshot, blocked
from moderation.reports where resolved_at is null order by created_at;

-- Retirer le contenu
delete from public.lists where id = '<liste>';
delete from menus.calendars where id = '<calendrier>';
select moderation.ban_product('<produit>');             -- un mot resté visible (voir § 3)

-- Bannir un compte (et fermer ses sessions), ou le supprimer
update auth.users set banned_until = 'infinity' where id = '<compte>';
delete from auth.sessions where user_id = '<compte>';
select accounts.delete_account('<compte>');

-- Débloquer, à la demande de la personne qui a bloqué (pas d'écran avant le lot 2)
delete from sharing.blocks where blocker_id = '<qui a bloqué>' and blocked_id = '<compte bloqué>';

-- Clore : 'removed' (contenu retiré), 'banned' (compte banni) ou 'dismissed' (sans suite)
select moderation.resolve_report('<signalement>', 'removed');
```

Le compte signalé d'une liste est toujours son propriétaire, même si l'article en cause vient d'un autre membre :
avant de bannir, vérifier qui l'a écrit (`select label, updated_by from public.list_items where list_id = '<liste>'
order by created_at desc;`).

### 3. Mots du catalogue en quarantaine (#173 §12)

Un mot du catalogue signalé est **masqué pour tous dès le premier signalement** (dépublié, raison `reported` ; les
apps l'effacent par `unpublished_products`). Les 150 mots du catalogue de départ sont approuvés d'office : un
signalement sur l'un d'eux est enregistré, clos et ignoré.

**Plafond** (garde contre un signalement en masse, des comptes anonymes se créant à volonté) : au plus **20 mises en
quarantaine sur 24 heures glissantes**, tous comptes confondus. Au-delà, le signalement est enregistré et part dans le
récapitulatif, parmi les « Autres signalements », mais le mot reste visible : le bannir en SQL si besoin
(`moderation.ban_product`). Le dommage d'une attaque est donc borné à 20 mots par jour, réparables d'une commande.

Le récapitulatif regroupe les mots en quarantaine, chacun avec un lien
`https://parcourses.hadrien.eu/moderation/#<jeton>` vers la page `site/moderation/`. La page montre le mot et un
bouton « Réapprouver » : un préchargement du lien (messagerie, antivirus) ne change rien, et un appel en GET de
`approve_product` échoue (PostgREST l'exécute en lecture seule). Réapprouvé, le mot revient pour tous et les
signalements suivants sont ignorés ; s'il contient entre-temps un terme refusé, il reste retiré (raison
`blocked_term`, levée par `catalog.restore_unblocked` si le terme l'est un jour). Sans réponse, il est banni au bout de
30 jours (job `moderation-hourly`). Le lien vaut jusqu'à cette date ; un second clic dit « déjà réapprouvé ».

Les mêmes gestes, sans le lien, dans l'éditeur SQL (rôle `postgres`) :

```sql
-- Mots en quarantaine, et date de leur bannissement
select p.id, u.published_name, r.quarantined_at, r.quarantined_at + interval '30 days' as banni_le
from moderation.product_reviews as r
inner join public.products as p on p.id = r.product_id
left join catalog.product_unpublications as u on u.product_id = r.product_id
where r.status = 'quarantined' order by r.quarantined_at;

-- Réapprouver par l'id (lien perdu ou expiré)
select moderation.approve_product_by_id('<produit>');

-- Après un signalement en masse : tout réapprouver sur une période (le récapitulatif donne la commande)
select moderation.approve_quarantined('<début>', '<fin>');

-- Bannir tout de suite : un mot en quarantaine, approuvé, ou resté visible (plafond atteint)
select moderation.ban_product('<produit>');

-- Lever un bannissement : le mot est réapprouvé et republié
select moderation.unban_product('<produit>');

-- Mots bannis
select p.id, u.published_name, r.decided_at
from moderation.product_reviews as r
inner join public.products as p on p.id = r.product_id
left join catalog.product_unpublications as u on u.product_id = r.product_id
where r.status = 'banned' order by r.decided_at desc;
```

Un signalement part dans un seul récapitulatif (`moderation.reports.notified_at`, posé après un envoi accepté), 200 au
plus par e-mail, les plus anciens d'abord. Chaque e-mail est un **lot figé** (`moderation.digest_batches`) : tant qu'il
n'est pas noté envoyé, chaque appel rend exactement le même contenu, et la clé d'idempotence de Resend (l'id du lot)
empêche un second e-mail dans les 24 h si l'envoi est passé mais pas sa note. Un envoi refusé (Resend en panne)
repart à l'identique l'heure suivante ; un lot qui ne part jamais bloque les suivants (voir
`select id, created_at, cardinality(report_ids) from moderation.digest_batches where sent_at is null;`). Les
signalements en attente : `select count(*) from moderation.reports where resolved_at is null and notified_at is null;`.

**Durée de conservation : un an après la création** (#315). Le job pg_cron `moderation-reports-purge` (04:57 UTC) appelle
`moderation.purge_reports()`, qui supprime les signalements d'un an ou plus, clos ou encore ouverts, et le lot resté en
attente qui en garderait une copie ; les plus récents de ce lot repartent dans un lot neuf. L'état d'un mot du catalogue
(`moderation.product_reviews`) reste : il ne désigne personne. Vérifier :
`select jobname, schedule from cron.job where jobname = 'moderation-reports-purge';`.

**Les récapitulatifs déjà reçus ne sont pas couverts** : ils gardent la photo du contenu et les ids des comptes. Les
effacer à la main au même terme, un an après les signalements qu'ils contiennent, dans la boîte `MODERATION_EMAIL_TO`. Même geste pour les messages reçus à
l'adresse de contact du site : au plus tard un an après la fin de l'échange (politique de confidentialité). Vider ensuite la corbeille.
Resend, qui les envoie, peut aussi en garder l'historique : vérifier sa durée de conservation dans son tableau de bord.
