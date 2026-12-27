# Site parcourses.hadrien.eu et liens d'invitation (#87, lot 87.7)

Le site statique `site/` est publié sur GitHub Pages, sous le domaine `parcourses.hadrien.eu`. Le CNAME DNS pointe
déjà vers `hadrienl.github.io`. Le site sert ces choses :

| Chemin | Rôle |
| --- | --- |
| `/` | Page d'accueil qui annonce l'app : promesse, fonctionnement, histoire, confidentialité, menus, cuisine, liens des stores. Statique et sans script : le tri du ticket se joue en CSS (deux boutons radio, `:has()`). Styles dans `home.css`, identité Marché (#307). Photos dans `photos/`. Image de partage `og.png` (1200 × 630), icônes `icon.svg`, `favicon-32.png` et `apple-touch-icon.png`, tirées de `design/app-icon/`. |
| `/i/#<jeton>` | Page d'une invitation quand l'app n'est pas installée : trois étapes, puis « Déjà installée ? Ouvrir dans l'app » (`parcourses://invitation#<jeton>`). Elle est statique et ne fait aucun appel réseau. Le jeton reste dans le fragment : il n'est jamais envoyé à l'hébergeur. |
| `/moderation/#<jeton>` | Page de l'équipe, ouverte depuis le récapitulatif horaire des signalements (#173 §12) : elle montre un mot du catalogue en quarantaine et le réapprouve au clic sur « Réapprouver » (RPC `moderation_preview` puis `approve_product`, clé publishable, CSP `connect-src` vers Supabase seulement). L'ouverture seule ne change rien : un préchargement est sans effet. Le jeton reste dans le fragment, est retiré de l'adresse affichée, et ne part que dans le corps d'un POST, sans Referer. `noindex`. Règles testées par `scripts/moderation_page_test.ts`. |
| `/aide/agents/<agent>.mp4` | Vidéos d'aide à la connexion d'un agent, lues par les apps après un toucher (#385) : `claude.mp4`, `chatgpt.mp4`. Musique discrète, sans paroles, moins de 1,5 Mo, fabriquées par `docs/design/385/render.mjs`. Adresses et durées : `shared/test-vectors/agent-guide/guides.json`. Les apps déjà installées utilisent ces adresses : ne pas les changer. |
| `/.well-known/apple-app-site-association` | Liens universels iOS : `QMJKZ67Z3H.app.parcourses`, chemin exact `/i/` avec un fragment non vide (`{"/": "/i/", "#": "?*"}`). |
| `/.well-known/assetlinks.json` | App Links Android : `eu.hadrien.parcourses` et les empreintes SHA-256 des certificats de signature. |

`scripts/check-site.ts` vérifie le site à chaque PR (workflow `pages`) :
- le CNAME, et `.nojekyll` (utile seulement si le site était un jour publié depuis une branche : publié par Actions,
  Jekyll ne tourne pas, et c'est `include-hidden-files` de l'artefact qui fait publier `.well-known/`) ;
- la forme de l'AASA et de `assetlinks.json`, et leur accord avec `APP_BUNDLE_ID` et `applicationId` ;
- aucune ressource distante dans les fichiers du site (pages, styles, scripts, SVG), avec une CSP `default-src 'none'` ;
- des ressources locales (`/…`) et des ancres internes (`#…`) qui existent, une image de partage servie depuis le domaine ;
- la règle du jeton, comparée au vecteur `shared/test-vectors/sharing/001` ;
- les vidéos d'aide : présentes aux adresses et avec les durées de `guides.json`, H.264 et AAC, moins de 1,5 Mo, aucune autre.

## Mise en place, une fois

Ces réglages sont à faire dans le dépôt GitHub, par son propriétaire :

1. *Settings → Pages* : choisir la source **GitHub Actions**.
2. Domaine personnalisé `parcourses.hadrien.eu`, puis « Enforce HTTPS » dès que le certificat est émis. Avec une
   publication par Actions, le fichier `site/CNAME` ne suffit pas : le domaine se règle aussi dans *Settings*.
3. Lancer le workflow `pages` (*Actions → pages → Run workflow*), ou pousser sur `main` une modification de `site/`.
4. Vérifier :
   - `curl -sI https://parcourses.hadrien.eu/.well-known/apple-app-site-association` répond 200 ;
   - `curl -s https://parcourses.hadrien.eu/.well-known/assetlinks.json` renvoie le JSON ;
   - l'outil de Google
     (`https://digitalassetlinks.googleapis.com/v1/statements:list?source.web.site=https://parcourses.hadrien.eu&relation=delegate_permission/common.handle_all_urls`)
     liste `eu.hadrien.parcourses`.

## Empreintes Android

`assetlinks.json` contient deux empreintes. La première est celle de la **clé de signature de l'app** gérée par
Google (`64:9C:…:8F:CC`), ajoutée au premier envoi sur Google Play (version 0.1.0, versionCode 2). C'est elle que
portent les APK installés depuis Play. On la trouve dans *Play Console → Protégé avec Play → Signature d'application*,
qui propose aussi l'extrait `assetlinks.json` prêt à copier. La seconde est celle du certificat de **debug** de la
machine de développement. Cette clé de debug a un mot de passe connu : si `~/.android/debug.keystore` fuyait, une
autre app `eu.hadrien.parcourses` signée avec elle ouvrirait les liens `/i/`. Les builds d'une autre machine ou de la
CI ne sont pas vérifiés. L'empreinte de debug peut rester tant que des
tests passent par un APK de debug, puis elle doit être retirée.

Pour lire une empreinte :

```sh
keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android | grep SHA256
```

## Déploiement de `send-invitation`

C'est l'utilisateur qui le lance, jamais un agent :

```sh
scripts/deploy-send-invitation.sh --dry-run   # affiche ce qui serait fait
scripts/deploy-send-invitation.sh
```

Le script lit `~/.config/parcourses/supabase.env`, qui doit contenir `SUPABASE_PROJECT_REF` et `RESEND_API_KEY`. La
CLI doit être connectée (`supabase login` ou `SUPABASE_ACCESS_TOKEN`). Le script pose ensuite trois secrets :

- `RESEND_API_KEY` ;
- `INVITATION_FROM`, par défaut `Parcourses <noreply@parcourses.hadrien.eu>` ;
- `INVITATION_BASE_URL=https://parcourses.hadrien.eu/i/`, **seulement si la page répond déjà**. Si elle ne répond
  pas, la valeur en place ne change pas. `--scheme-links` la retire, et les liens repassent en
  `parcourses://invitation#<jeton>`.

Il déploie la fonction avec `--no-verify-jwt` et, par défaut, `--use-api` : l'empaquetage se fait côté serveur,
sans Docker. La fonction n'a aucune dépendance, et un Docker arrêté (OrbStack, Docker Desktop) faisait échouer le
déploiement avec « error waiting for container: unexpected EOF ». `--docker` revient à l'empaquetage local. Le script
vérifie ensuite que la fonction répond 405 à un GET et 401 à un POST sans JWT.
Les secrets ne sont ni affichés ni passés en argument : ils transitent par un fichier temporaire en mode 600.

Le domaine d'envoi `parcourses.hadrien.eu` doit être vérifié chez Resend (SPF, DKIM), comme pour le SMTP de l'Auth
(`docs/hosted-supabase.md`). Laisser le **suivi des clics de Resend désactivé** : il réécrirait le lien, et le jeton
qu'il porte dans son fragment.

La page `/i/` retire le jeton de l'adresse affichée et de l'historique du navigateur (`history.replaceState`) dès
qu'elle l'a lu. Elle masque « Ouvrir dans l'app » tant que le JavaScript n'a pas trouvé de jeton valide.

## Apps

- **iOS** : l'entitlement `com.apple.developer.associated-domains` contient `applinks:parcourses.hadrien.eu`, et
  `ParcoursesInvitationHost = parcourses.hadrien.eu`.
- **Android** : un `intent-filter` avec `android:autoVerify="true"` (https, hôte `parcourses.hadrien.eu`,
  `pathPrefix="/i/"`), et `parcourses.invitationHost=parcourses.hadrien.eu`.

Ces réglages viennent dans les PR des apps du lot 87.7. Tant qu'ils ne sont pas publiés, un lien https ouvre la page
`/i/`, et son bouton « Ouvrir dans l'app » passe par le schéma.

## Page d'accueil

- **Textes à valider** : l'histoire d'origine (section `#histoire`) est une version courte et anonyme, à personnaliser.
- **Liens des stores** : liens actifs vers l'App Store et Google Play, ici et sur `/i/`, avec `rel="noopener noreferrer"`
  et sans fragment. Ce sont les seuls liens sortants admis par `check-site.ts` (liste `STORE_LINKS`) : changer une
  adresse, c'est la changer dans les pages et dans cette liste.
- **Pages légales** (#87, lot 87.8) : le pied de page pointe vers `/confidentialite/`, `/supprimer-mes-donnees/` et `/regles/` (règles d'utilisation, #173 : les apps y renvoient depuis À propos et sous « Inviter » et « Accepter »).
  `check-site.ts` vérifie qu'elles existent, et, avec `--publish` (workflow `pages`, sur `main`), qu'il n'y reste
  aucun passage entre crochets (`[…]`).
- **Styles** : `home.css` ne sert qu'à la page d'accueil. `landing.css`, l'ancienne feuille, reste la base de `/oauth/`
  (`oauth.css` en reprend les variables) : ne pas la supprimer.
- **Photos** : `site/photos/` contient des copies de `shared/catalog/photos/256/`, comparées par `check-site.ts`. Pour en
  ajouter une ou suivre le catalogue, la recopier. Seule `plat.webp` vient d'ailleurs : `design/182/plat.webp`, image
  générée pour #182.
- **Régénérer `og.png`** après un changement du héros : capture à 1200 × 630 de `design/307-og.html`, servi depuis la racine
  du dépôt, puis palette réduite avec
  `ffmpeg -i brut.png -vf "split[a][b];[a]palettegen=max_colors=200[p];[b][p]paletteuse=dither=none" site/og.png`.
