# Menus et accès MCP — #158

Architecture validée : serveur MCP hébergé dans Supabase, CRUD en base, lecture et synchronisation des apps. Le téléphone n'a pas besoin d'être ouvert pour que l'agent prépare les menus.

## Usage

Ouvrir l'onglet « Menus ». Créer un calendrier et, si nécessaire, inviter d'autres personnes par leur adresse e-mail. Un e-mail est envoyé et les invitations sont visibles dans leurs menus lorsqu'elles se connectent avec cette adresse ; elles doivent être acceptées. Propriétaire, éditeur et lecteur sont distingués. Le propriétaire peut retirer un membre ; les droits des listes générées suivent les accès hérités, sans retirer les accès directs préexistants.

Les recettes sont ajoutées/modifiées/supprimées par l'agent. L'app affiche sept journées, les plats ordonnés et les parts. Toucher un plat ouvre ingrédients et préparation. Les parts inconnues sont affichées comme telles et empêchent la génération des courses.

« Faire les courses » crée une nouvelle liste pour une période inclusive (32 jours maximum). La date de départ suggérée suit la fin de la dernière période générée encore associée à une liste ; la fin suggérée est sept jours après le départ, conformément à l'exemple 8–15 janvier. La liste est un instantané : elle ne change pas automatiquement lorsque les menus changent. Les quantités sont multipliées par les parts et additionnées en décimal exact pour un même libellé complet et des unités compatibles. Masse, volume et pièces restent distincts ; aucune équivalence poids/volume n'est devinée. Le classement en rayons réutilise les listes existantes.

L'action explicite « Déclarer les achats terminés » confirme que les ingrédients sont disponibles et marque les révisions couvertes « Prêt à cuisiner ». Une confirmation explicite permet de terminer même si toutes les lignes ne sont pas cochées. Modifier un plat invalide sa couverture et affiche un avertissement ; une fermeture de visite de courses seule ne termine pas le batch. Une liste supprimée ne prouve plus une couverture.

### Recettes depuis la liste (#181)

À la génération, chaque article garde le lien vers le ou les ingrédients de recette dont il vient (`menus.item_sources` : article, lot, repas, index de l'ingrédient dans l'instantané, identité, part et unité). Les listes générées avant #181 ont été rattachées par leur libellé, pour les seuls articles créés par la génération (même `created_at` que le lot) ; un article déjà renommé ou ajouté à la main reste sans lien. Un article renommé, coché ou dont la quantité change garde ses liens ; un article supprimé ou un repas retiré du calendrier les perd ; un article déplacé vers une autre liste ne les fait valoir que dans la liste produite par le lot (aucune recette sur la liste d'arrivée).

`menus_execute('list_recipes', {list_id})`, en lecture et sans `request_id`, renvoie pour toute la liste les recettes **actuelles** des repas liés (`recipes` : `entry_id`, `date`, `position`, `servings`, `revision`, `recipe`) et une entrée par article et par repas (`uses` : `item_id`, `entry_id`, `ingredient_indexes`, `amount`, `unit`, `quantity`). La part (`amount`, `quantity`) est celle calculée à la génération ; `ingredient_indexes` désigne l'ingrédient dans la recette actuelle (index d'origine s'il porte toujours la même identité dans la même unité, sinon les ingrédients de même identité et de même unité, sinon vide). Contrat : `shared/contracts/list-recipes-v1.schema.json`.

Droits : propriétaire ou membre de la liste, même sans accès au calendrier ; seules les recettes liées à un article de la liste sont renvoyées, rien d'autre du calendrier. Autres comptes : `42501 list_access_denied`. Refusé aux agents MCP.

## Connexion d'un agent

URL de production : `https://wqqnehsbepwpsjfvdpuh.supabase.co/functions/v1/menus-mcp`.

Ajouter cette URL comme connecteur distant. La page `https://parcourses.hadrien.eu/oauth/` permet la connexion par code e-mail à un compte Parcourses existant, puis le choix explicite des calendriers et du droit de lecture ou modification. Aucun calendrier n'est coché par défaut. Les autorisations se révoquent dans « Agents autorisés » de l'app.

Clients natifs (Codex CLI, app Codex) : le code revient sur un récepteur `http://127.0.0.1:<port>/callback/…` que le client ferme 300 s après avoir ouvert l'autorisation (délai fixe, mode `--no-browser` compris). La page affiche le temps restant et, une fois le délai passé (285 s, avec une marge), bloque l'accord et demande de relancer `codex mcp login parcourses`, au lieu de rediriger vers une page morte. Ce récepteur n'est joignable que depuis un navigateur de la même machine que le client (RFC 8252) : si l'autorisation s'ouvre ailleurs (navigateur d'une VM distante, comme celui que l'app ChatGPT iOS a ouvert pour piloter Codex, ou autre appareil), la page `127.0.0.1` ne charge jamais ; copier alors son adresse dans `codex mcp login parcourses --no-browser`, dans les 5 minutes. Pour qu'une nouvelle tentative soit rapide, le jeton de rafraîchissement de la session Parcourses est conservé 30 minutes au plus dans le `localStorage` du site (jamais le jeton d'accès) ; « Changer de compte » l'efface. L'écran d'accord affiche l'hôte de retour, choisi par le client et non modifiable par son nom. Les clients à retour HTTPS (Claude, ChatGPT) n'ont pas de compte à rebours.

OAuth Authorization Code + PKCE, enregistrement dynamique du client et rotation des jetons sont fournis par Supabase Auth. Le hook `menus_access_token_hook` donne aux jetons OAuth le rôle isolé `menu_agent` : ils ne reçoivent pas les privilèges des sessions mobiles. Seule la RPC `menus_execute` est accessible à ce rôle. Les droits effectifs sont l'intersection du consentement par client/calendrier et du rôle actuel dans le calendrier ; ils sont revérifiés à chaque appel.

Les outils MCP sont `calendars_list`, `calendar_entries_list`, `calendar_entry_get`, `calendar_entry_create`, `calendar_entry_update`, `calendar_entry_delete`. Une écriture exige une `request_id` UUID conservée lors d'un réessai ; modifier/supprimer exige la dernière `expected_revision`. Un conflit impose une relecture. Le serveur ne génère pas lui-même les recettes.

Le endpoint utilise Streamable HTTP stateless, réponses JSON et protocole `2025-11-25`. Les métadonnées de ressource sont annoncées dans le challenge `WWW-Authenticate`. Les données utilisateur ne figurent pas dans les métadonnées publiques.

## Contrat de recette

Contrat publié dans `shared/contracts/menu-recipe-v1.schema.json`, dérivé du schéma des outils. Profil strict de Schema.org Recipe en JSON-LD : recette pour une portion, ingrédients `PropertyValue` avec quantité numérique positive, étapes `HowToStep` ordonnées. Unités : `GRM`, `KGM`, `MLT`, `CLT`, `LTR`, `C62`. Quantités et parts peuvent avoir trois décimales au plus. Les ingrédients non quantifiés « au goût » doivent être clarifiés par l'agent ; ils ne sont jamais silencieusement éliminés des achats. Les instructions doivent éviter les quantités en prose qui deviendraient fausses lors d'un changement de parts.

**Temps (#225).** `prepTime` (travail actif, au moins une minute), `cookTime` (`PT0M` sans cuisson) et `totalTime` (temps avant de passer à table : préparation + cuisson + attentes comme repos, marinade, levée, refroidissement ou mise au frais), en durée ISO 8601 limitée aux heures et minutes entières (`PT1H5M`), au plus 100 h. Un temps absent n'est pas refusé : la recette est enregistrée avec un avertissement `time_missing` par temps manquant, à corriger par l'agent ; les recettes antérieures n'en ont pas et le portent à la relecture. Sont refusés une forme invalide (`invalid_recipe: prepTime`) et un total plus court que préparation + cuisson (`invalid_recipe: totalTime < prepTime + cookTime`). L'avertissement `wait_not_counted` signale des étapes qui font attendre (« mariner », « repos », « au frais »…) alors que `totalTime` égale préparation + cuisson. Le serveur ne sait pas si cette attente se déroule pendant une autre étape : le message demande d'ajouter la durée seulement si elle allonge vraiment la recette, et de ne rien changer sinon. La contrainte de la table n'admet que la clé `totalTime` en plus : la forme des temps n'est contrôlée qu'à l'écriture d'une recette, pour qu'une recette ancienne puisse changer de jour. Règles de lecture des apps et rappel « à lancer la veille » : `shared/test-vectors/recipe-times/`.

**Étapes courtes (#180).** `step_too_short` signale une étape de moins de 25 caractères, sauf assaisonnement ou service (« Saler et poivrer. », « Servir. ») et geste élémentaire de préparation qui nomme son produit, à l'infinitif ou à l'impératif (« Peler et hacher l'ail », « Rincez le riz », « Huiler la poêle »). Restent signalées les cuissons et les attentes, même après un geste simple (« Cuire les pâtes », « Peler et cuire l'ail », « Mélanger à la poêle », « Mélanger au frais »), les étapes courtes avec une durée chiffrée (« Ajouter l'ail, 5 min »), les coupes sans forme (« Couper l'oignon », mais « Couper l'oignon en dés » ou « finement » suffit) et les gestes sans produit (« Mélanger le tout. », « Couper en deux. »). Le contrôle compare des listes de mots, sans analyser la phrase : un verbe absent des listes est signalé en tête d'étape, mais peut passer après un geste admis. Les listes sont dans `menus.recipe_warnings`. Aucun avertissement ne bloque l'enregistrement ; la consigne est de ne pas allonger une durée ou une étape juste pour le faire disparaître.

**Parts (#180).** La recette est toujours pour une portion (`recipeYield` à 1) ; `servings` porte les parts du repas. L'agent prend le nombre dit par l'utilisateur, sinon celui de la source (`recipeYield` « 4 personnes » → `servings` 4), et divise les quantités de la source par le nombre de parts de celle-ci. Si aucun n'est connu, il laisse `null` sans deviner ni mettre 1 : l'app affiche « Parts à préciser » et les quantités pour une personne, et la génération des courses est refusée (`parts_required`) tant que l'agent n'a pas renseigné les parts. À la modification, `servings` absent garde la valeur, `null` l'efface.

**Assaisonnement (#180).** Consigne d'`initialize`, rappelée dans les champs `name` des ingrédients et `text` des étapes : une recette salée dit, dans l'étape concernée, quand saler et poivrer, avec un repère qui reste juste quel que soit le nombre de parts (« une pincée de sel par personne », « tout le cumin », « goûter, puis rectifier »), de même pour épices, herbes et eau de cuisson ; si un ingrédient apporte déjà du sel (parmesan, lardons…), l'étape dit quoi faire (saler moins, goûter avant de rectifier, ou ne pas saler) et le poivre reste indiqué dans tous les cas. Sel, poivre et épices employés dans les étapes figurent aussi dans les ingrédients, un par ligne (« sel » et « poivre » séparés, une portion, unité du schéma), et aucun assaisonnement listé ne manque dans les étapes. Consigne seule : aucun avertissement calculé ne contrôle l'assaisonnement.

Une recette est embarquée dans chaque entrée planifiée : modifier une entrée n'altère pas les autres recettes. Date civile sans fuseau, position stable, nombre de parts propre à l'entrée. Le statut prêt est calculé d'après une révision couverte, jamais fourni par l'agent.

## Synchronisation et confidentialité

La vue ouverte relit le snapshot toutes les trois secondes au premier plan ; iOS réagit également aux signaux de synchronisation existants. Les apps conservent le dernier snapshot reçu dans un cache propre au compte, signalent le mode hors connexion et le remplacent après reconnexion. La déconnexion/suppression purge ce cache. Les écritures partagées sont confirmées en ligne ; aucune écriture de menus hors ligne n'est annoncée comme réussie.

Le schéma SQL `menus` n'est pas exposé par PostgREST et ses tables sont sous RLS sans privilèges clients. Les RPC privilégiées contrôlent l'appelant, les rôles, les consentements et les révisions. Les jetons et sessions ne sont pas écrits dans les journaux ni dans les URL de la page web. La page de consentement conserve la session en mémoire uniquement.

## Déploiement et validation

- Migrations #158 : `20261206211713_weekly_menus.sql`, puis `20261206234549_weekly_menus_hardening.sql`, `20261207001225_weekly_menus_invitations.sql`, puis `20261207002307_weekly_menus_validation.sql`.
- `scripts/deploy-menus.py --apply-migration` applique et enregistre uniquement les migrations de menus manquantes, dans une transaction chacune.
- `scripts/deploy-menus.py --configure-auth` active OAuth, la page `/oauth/`, le hook d'isolation et le site public. Refuse d'écraser un hook différent déjà actif. Le script générique `hosted-auth-config.py` maintient ensuite les réglages OAuth/hook, sans toucher à `site_url`.
- Déployer `menus-mcp` et `send-calendar-invitation` avec `verify_jwt=false` : l'identité est vérifiée par PostgREST, pas par l'ancienne passerelle JWT.
- Publier `site/oauth/` avec le site existant. La publication manuelle du workflow Pages autorise un ref de fonctionnalité, soumis aux restrictions de l'environnement GitHub Pages ; aucun push sur main n'est nécessaire.
- `scripts/test-menus-hosted.py` crée un compte et un client OAuth éphémères, teste le parcours réel sans envoyer d'e-mail, puis nettoie compte, client et listes de test.
- Tests locaux : 33 assertions SQL transactionnelles ; tests de protocole MCP ; tests du contrat mobile iOS et de la configuration Auth ; builds des deux plateformes et contrôles statiques.

Les anciens POC de serveur mobile et schémas de relais sont des archives d'étude ; ils ne participent pas à cette architecture.

### Installation Android à côté de Play

La signature Play empêche de remplacer directement l’app par un APK local. Construire le debug avec `-Pparcourses.preview=158 -Pparcourses.env=prod` ajoute le suffixe de package `.menus158` et préserve l’installation existante. Cet aperçu possède ses propres données locales ; se connecter au même compte pour retrouver les données partagées.
