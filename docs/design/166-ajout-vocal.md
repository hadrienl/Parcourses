# #166 : ajouter des articles à la voix

> **Conception validée le 2026-12-07** : les quatre recommandations du §9 sont retenues, décisions au §10.
> Base de lecture : `main` (7e5ad81). Les API citées ont été vérifiées dans la documentation officielle le
> 2026-12-07 (liens au §13).

## 1. La demande

> « Je voudrais pouvoir ajouter des articles en vocal. Donc bouton micro à côté du champ, Siri en priorité si
> disponible ou autre IA pour Android, et reconnaissance vocale. »

Trois chemins, par ordre d'utilité réelle :

1. **Le bouton micro dans l'app**, sur l'écran Liste et en mode courses. C'est le cœur du ticket. Il marche sur les
   deux plateformes, en français, sans réseau.
2. **L'assistant système sans ouvrir l'app** : « Dis Siri, ajoute un article dans Parcourses ». Faisable sur iOS, avec
   des limites (§4). Sur Android, aucun assistant ne sait aujourd'hui écrire dans une liste tierce en français (§5).
3. **La dictée du clavier**, qui existe déjà dans le champ sur iOS et sur la plupart des claviers Android. Elle ne
   découpe pas une phrase en plusieurs articles ; c'est ce que le bouton micro apporte en plus.

## 2. Constat

### 2.1 Saisie d'un article aujourd'hui

| | iOS | Android |
| --- | --- | --- |
| Champ, écran Liste | `ListDetailView.dock` (`ListDetailView.swift:534-579`) : capsules de suggestions, puis `TextField` `quickEntry` (`:560`) et bouton « + » icône seule `addItem` (`:565`), dans un `.floatingDock()` en `safeAreaInset(.bottom)` | `Dock` (`ListDetailScreen.kt:507-563`) : `AssistChip`s, puis `EntryField` (`:589-618`, `TextField` `quickEntry` + `IconButton` « + » `add`, activé seulement si le champ n'est pas vide) et le bouton « Courses » ; en `Column` aux grandes tailles de texte |
| Champ, mode courses | `ShoppingView.entryField` (`ShoppingView.swift:534`, `shoppingEntry`), dans un `ViewThatFits` avec « Terminer » | `ShoppingDock.EntryField` (`ShoppingDock.kt:124-146`) |
| Validation | `ListDetailModel.submit()` (`ListDetailModel.swift:158`) ; `ShoppingSession.submit()` (`ShoppingSession.swift:541`) | `ListDetailViewModel.submit()` (`:311`) → `add()` → `write()` → `addOrMerge()` (`:436`) ; `ShoppingViewModel.submit()` (`:503-535`) |
| Lecteurs (rôle `viewer`) | le dock est remplacé par `readOnlyNote` | `requireEditableList` lève `ReadOnly` ; `canEditItems` masque la saisie |

Une saisie donne **un seul article**. Rien ne découpe « lait, pain et œufs ».

### 2.2 Du texte à l'article classé et synchronisé

Le chemin est le même sur les deux plateformes, et il est entièrement local jusqu'à la file d'envoi :

1. **`EntryAnalyzer.analyze(text)`** (iOS `AppEnvironment.swift:336`, Android `core/data/.../EntryAnalyzer.kt`) :
   - `QuickEntryParser.parse` sépare quantité et libellé : `2 lait`, `1,5 kg de pommes`, `500g`, `6x33cl`, `lait x2`,
     `x2 lait`. Il enlève le partitif « de / d' ». **Chiffres seulement** : « trois yaourts » reste un libellé.
     Les deux ports sont testés chacun de leur côté ; **pas de vecteurs partagés** pour ce parseur.
   - `CategoryClassifier.classify` donne le rayon : mots-clés et expressions, correction d'une faute, repli sur
     `other`. Dictionnaire embarqué venu de `shared/categories/`, vecteurs `shared/test-vectors/categorize/`.
2. **Règle de fusion** `ItemQuantity.entryMergeTarget` : un article non coché de même nom, accents compris,
   reçoit la quantité au lieu d'être dupliqué, s'il n'en a pas ou si elle a la même unité.
3. **Écriture** : `addItem` (SwiftData `SwiftDataRepositories.swift:125`, Room `RoomListRepository.kt:130`) insère
   l'article et sa ligne d'outbox dans la même transaction, puis `onEnqueue()` réveille la synchro (`SyncEngine` iOS,
   `ListSyncWorker` Android).
4. **Listes partagées** : les autres membres reçoivent le signal temps réel et relisent la liste. Le produit est
   rattaché plus tard, côté serveur (`resolve_products`).
5. **Tri** : regroupement par rayon sur l'écran Liste ; en mode courses, l'article reçoit une place estimée dans le
   parcours (`SortEngine.sortItems` / `sortItems`) et il est surligné.

**Conséquence** : un article dicté n'a besoin d'**aucun chemin nouveau**. Il suffit de produire une liste de textes
`« 3 yaourts »`, `« lait »`… et d'appeler, pour chacun, la même fonction que la touche « + ». File d'envoi, partage,
tri, surlignage et Live Activity suivent.

### 2.3 Plateformes

| | iOS | Android |
| --- | --- | --- |
| Cible minimale | **iOS 18.0** (`project.yml`), Swift 6, API 26 / 27 sous `#available` | **minSdk 26**, targetSdk 36, compileSdk 37 |
| Micro | aucune clé `NSMicrophoneUsageDescription` ni `NSSpeechRecognitionUsageDescription` | pas de `RECORD_AUDIO` |
| Reconnaissance vocale | aucun `import Speech` | aucun `SpeechRecognizer` / `RecognizerIntent`, aucun `<queries>` |
| Intents / assistant | un seul `AppIntent` : `CheckNextItemIntent` (Live Activity, non découvrable). Pas d'`AppShortcutsProvider`, pas d'`AppEntity` | pas de `shortcuts.xml`, pas d'App Actions, pas de widget |
| Données hors de l'app | magasin SwiftData dans le groupe d'apps `group.app.parcourses` | Room dans l'app |
| Liste « courante » | **aucune** : l'identifiant de liste vit dans la route | **aucune** |
| Langue | français seulement | français seulement |

## 3. La dictée dans l'app

### 3.1 iOS

| API | Versions | Où se fait la reconnaissance | Remarques |
| --- | --- | --- | --- |
| `SpeechAnalyzer` + `SpeechTranscriber` | iOS 26+ | **sur l'appareil**, modèles téléchargés une fois par le système (`AssetInventory`) et partagés entre apps | tous les appareils ne l'ont pas : tester `isAvailable` / `supportedLocales` |
| `SpeechAnalyzer` + `DictationTranscriber` | iOS 26+ | sur l'appareil, mêmes modèles que la dictée du clavier | repli conseillé par Apple pour les appareils plus anciens ; accepte des `contextualStrings` |
| `SFSpeechRecognizer` (ancienne API) | iOS 10+ | **serveur Apple par défaut** ; sur l'appareil seulement avec `requiresOnDeviceRecognition`, si `supportsOnDeviceRecognition` | 1 min d'audio au plus, quotas par jour, autorisation « Reconnaissance vocale » en plus du micro, moins précise hors ligne |
| Dictée du clavier | toutes | sur l'appareil en français, sans réseau | déjà là ; aucune API pour la déclencher depuis l'app |

- **Autorisations** : d'après Apple, la demande « Reconnaissance vocale » ne concerne que `SFSpeechRecognizer` ; les
  modules de `SpeechAnalyzer` n'envoient pas l'audio. Il reste l'autorisation **micro**
  (`NSMicrophoneUsageDescription`, règle d'AVFoundation).
- **Français** : aucune liste publiée ; on vérifie `supportedLocale(equivalentTo: fr_FR)` au lancement de l'écoute.
- **Hors ligne** : oui, une fois le modèle installé. Le premier usage peut demander un téléchargement (réseau) :
  l'app l'annonce (« Préparation de la dictée… ») et, sans réseau, renvoie vers la dictée du clavier.
- **Capture audio** : `AVAudioEngine` → `AnalyzerInputConverter` sur iOS 26 ; `CaptureInputSequenceProvider` lit le
  micro directement sur iOS 27. Session audio `.record` / `.measurement`, rendue à la fin pour ne pas couper la
  musique plus que le temps de l'écoute.
- **Vocabulaire** : `DictationTranscriber` accepte des `contextualStrings`. On lui passe les libellés des suggestions
  de la liste (déjà calculés pour les capsules) : marques et produits habituels sont mieux reconnus.

**Proposition technique** : `SpeechTranscriber`, repli sur `DictationTranscriber`, derrière `#available(iOS 26)`.
**Sous iOS 18 à 25, pas de bouton micro** (la dictée du clavier reste) : on évite l'autorisation « Reconnaissance
vocale », l'audio envoyé chez Apple et une seconde implémentation pour une part de parc qui décroît. Alternative :
`SFSpeechRecognizer` avec `requiresOnDeviceRecognition`, bouton masqué si le français n'est pas disponible sur
l'appareil (question Q4, §9).

### 3.2 Android

| API | Versions | Où | Remarques |
| --- | --- | --- | --- |
| `SpeechRecognizer.createOnDeviceSpeechRecognizer` | API 31+ | **sur l'appareil** | `checkRecognitionSupport` et `triggerModelDownload` (API 33+) pour savoir si le français est là et le télécharger. La référence marque désormais ces méthodes « *Deprecated in API level 10000* » (SDK non publié), sans remplaçant nommé : à surveiller |
| `SpeechRecognizer.createSpeechRecognizer` | toutes | service par défaut de l'appareil, qui « *is likely to stream audio to remote servers* » | `RECORD_AUDIO` + `<queries>` sur `android.speech.RecognitionService` |
| `RecognizerIntent.ACTION_RECOGNIZE_SPEECH` | toutes | activité système (Google en général) : c'est elle qui enregistre | pas de `RECORD_AUDIO` pour l'app ; boîte de dialogue système ; `EXTRA_PREFER_OFFLINE` « *may have no effect* » ; `EXTRA_BIASING_STRINGS` ; `ActivityNotFoundException` possible |
| ML Kit GenAI Speech Recognition | minSdk 26, mode de base API 31+ | sur l'appareil | **alpha** ; fr-FR en bêta. Remplaçant probable, pas encore pour une app publiée |

**Proposition technique** :

1. **API 33+ et français disponible sur l'appareil** (`checkRecognitionSupport`) : reconnaissance sur l'appareil,
   dans notre propre interface (même panneau que sur iOS), `EXTRA_BIASING_STRINGS` avec les suggestions.
   Si le modèle manque : `triggerModelDownload`, puis repli ci-dessous en attendant.
2. **Sinon** (API 26-32, ou pas de modèle français) : `RecognizerIntent` ; l'app ne touche pas l'audio, reçoit le
   texte et ouvre le même panneau de relecture. Si aucune activité ne répond, le bouton micro est masqué.

Le chemin 2 est la « reconnaissance vocale en repli » de la demande. Le chemin 1 évite la boîte de dialogue Google et
garde l'audio sur l'appareil.

### 3.3 En mode courses

Même bouton, même panneau, même résultat que la touche « + » : place estimée dans le parcours, surlignage, Live
Activity / Live Update. Spécificités :

- **une main** : le bouton micro est à portée de pouce, dans le dock, et l'écoute s'arrête seule après 2 s de
  silence ; on peut valider sans viser un petit bouton ;
- **bruit du magasin** : la relecture (§6) est le garde-fou ; aucune validation sans geste ;
- l'écoute ne bloque ni la coche ni le défilement de la liste derrière le panneau (panneau non modal sur iPhone,
  `ModalBottomSheet` partiel sur Android).

## 4. Siri : ce que « en priorité » peut vouloir dire

Deux lectures, qui ne s'excluent pas :

**(a) Siri derrière le bouton micro.** Ce n'est pas possible : aucune API ne lance Siri ni la dictée système depuis
une app. Le moteur derrière le bouton est celui de la dictée d'Apple (`SpeechAnalyzer`), donc la même qualité de
reconnaissance que Siri, sans quitter l'écran.

**(b) Ajouter sans ouvrir l'app.** Faisable avec App Intents, avec ces limites (documentation d'Apple) :

| Règle | Effet pour Parcourses |
| --- | --- |
| La phrase d'un App Shortcut **doit contenir le nom de l'app** | « Dis Siri, ajoute un article dans Parcourses ». « Ajoute du lait à ma liste » tout court part dans Rappels, et aucune app tierce ne peut devenir l'app de listes par défaut (les catégories d'apps par défaut n'en ont pas) |
| Une phrase porte **au plus un paramètre**, choisi parmi des valeurs connues (`AppEntity` / `AppEnum`) | le texte libre (« du lait et des œufs ») ne peut pas être dans la phrase. Siri le **demande ensuite** : « Qu'est-ce que je dois ajouter ? ». Le paramètre de la phrase peut être **la liste** (`ShoppingListEntity`) : « Ajoute à Courses de la semaine dans Parcourses » |
| Exécution en arrière-plan | `openAppWhenRun = false` (iOS 18), `supportedModes = [.background]` (iOS 26+). L'intent tourne dans le processus de l'app, lit et écrit le magasin SwiftData (déjà dans le groupe d'apps), met en file d'envoi, tente la synchro |
| 10 App Shortcuts au plus | un seul suffit |
| Siri « IA » (App Intents en outil, `@AppIntent(.tool)`, iOS 27.3 bêta) | **préversion développeur**, interdite aux versions publiées sur l'App Store ; ajouter un outil retire les App Shortcuts de Siri ; et Siri IA est **indisponible dans l'UE** sur iPhone à ce jour. Rien à faire maintenant |
| Domaine de schéma **Rappels** (`createReminder`, iOS 27) | permettrait des formulations plus naturelles, mais c'est un domaine « rappels », pas « courses », et le nom de l'app reste nécessaire en arrière-plan. À réévaluer plus tard (ticket séparé) |

**Le même intent sert ailleurs, sans coût en plus** : app Raccourcis, **bouton Action** (iPhone 15 Pro et suivants),
**Commande** du Centre de contrôle et de l'écran verrouillé (`ControlWidget`, iOS 18) qui lance l'intent.

**Réponse de Siri** : « J'ai ajouté lait, 3 yaourts et œufs à Courses de la semaine. » Pas de relecture visuelle
dans Siri (le découpage peut se tromper) : on énumère ce qui a été ajouté, et l'utilisateur corrige dans l'app.
Une confirmation (`requestConfirmation`) avant l'écriture est possible, au prix d'un échange de plus (Q2).

## 5. Android : l'assistant de l'appareil

| Piste | État au 2026-12-07 | Verdict |
| --- | --- | --- |
| **App Actions** (`shortcuts.xml`, BII `actions.intent.UPDATE_ITEM_LIST` « Add milk to my … list ») | BII **en-US seulement** ; la documentation parle de l'Assistant Google, sans mention de Gemini, qui le remplace sur les téléphones. Aucune preuve officielle que Gemini lise `shortcuts.xml` | **Impossible en français** |
| **Gemini, ajout à une liste** | n'écrit que dans Google Keep (et les notes de quelques constructeurs) et Google Tasks | **Impossible** pour une app tierce |
| **AppFunctions** (`androidx.appfunctions`, Android 16+) | préversion expérimentale ; pour que Gemini les appelle, inscription à la préversion *Connected Apps Platform*, revue de Google, testeurs listés seulement avant publication. L'exemple de Google est justement `addItemsToShoppingList(items)` | **Limité** : bonne cible, pas prête pour tous les utilisateurs. Ticket exploratoire |
| **Raccourci d'app** (appui long sur l'icône, `ShortcutManager` / `shortcuts.xml` statique) « Dicter des articles » | stable, toutes versions | **Faisable** : ouvre la dernière liste avec l'écoute lancée. Deux gestes, pas de voix pour démarrer |
| **Reconnaissance vocale en repli** | §3.2 | **Faisable** |

**Proposition** : en première version, bouton micro + raccourci d'app. AppFunctions dans un ticket exploratoire,
ouvert quand Google ouvre l'accès hors préversion (Q3).

## 6. Du texte dicté aux articles

### 6.1 `SpokenEntrySplitter` (nouveau, partagé)

Un module pur, même nom et même comportement sur les deux plateformes, référence TypeScript
`shared/reference/spoken_entry.ts`, vecteurs `shared/test-vectors/spoken-entry/` (format de `quantity/`). Il
transforme une transcription en une liste de saisies, chacune passée ensuite à l'`EntryAnalyzer` existant.

1. **Nettoyage** : minuscules pour l'analyse (le libellé garde la casse dictée), formules d'appel retirées en tête
   (« ajoute », « il faut », « il me faut », « achète », « mets », « rajoute ») et en queue (« à la liste »,
   « s'il te plaît »).
2. **Découpage** sur la ponctuation (`,` `;` `.` retour à la ligne) et sur « et », « puis », « aussi »,
   « avec » en tête de morceau. **Garde-fou** : on ne coupe pas sur « et » si l'expression entière est un mot-clé
   connu du dictionnaire de rayons (`keywords.fr.json`, ex. « sel et poivre » si elle y est) ou un libellé
   d'article déjà présent dans la liste ou ses suggestions.
3. **Nombres en lettres** → chiffres en tête de morceau : un… vingt, trente… cent, « cent cinquante »,
   « cinq cents », « une douzaine » → 12, « une demi-douzaine » → 6, « un demi » / « une demi » → 0,5 devant une
   unité. « Un / une » seul **n'est pas une quantité** (« une baguette » → `baguette`, sans quantité).
4. **Unités dites en entier** → abréviations du parseur : kilo(s)/kilogramme(s) → kg, gramme(s) → g, litre(s) → l,
   centilitre(s) → cl, « paquet(s) », « boîte(s) », « bouteille(s) », « pack(s) » restent dans la quantité
   (« 2 paquets de pâtes » → quantité `2 paquets`, libellé `pâtes`), comme la saisie clavier libre le permet déjà.
5. **Articles retirés** en tête : du, de la, de l', des, d', le, la, les, l', un peu de.
6. **Doublons dans la même phrase** : fusionnés (« du lait… et du lait » → un article).

Sortie : `[String]` de saisies normalisées (« 3 yaourts », « lait », « 1 kg pommes »), passées à `EntryAnalyzer`.
Le parseur clavier ne change pas ; seuls les nombres en lettres pourraient lui être ajoutés plus tard.

Exemple : « Il me faut du lait, trois yaourts nature et un kilo de pommes » →
`lait` · `3 yaourts nature` · `1 kg pommes`.

**Pas d'IA générative** pour ce découpage en première version : règles déterministes, testables, identiques sur
les deux plateformes, hors ligne, rien ne quitte l'appareil. Foundation Models (iOS 26) ou Gemini Nano pourraient
améliorer les cas ambigus plus tard, mais casseraient la parité testée par vecteurs.

### 6.2 Écriture groupée

Nouvelle fonction de modèle `submit(entries:)` (iOS `ListDetailModel` / `ShoppingSession`, Android
`ListDetailViewModel` / `ShoppingViewModel`) qui applique, pour chaque saisie, le même `analyze` → règle de fusion →
`addItem`, sous le verrou d'écriture existant (`writes` sur Android). Une seule annonce d'accessibilité à la fin.
Une transaction par article suffit (l'outbox est déjà atomique par article) ; la synchro est réveillée une fois.

**Fusion avec la liste.** Le découpage garde exprès deux saisies pour « un kilo de pommes et trois pommes » ; la
seconde ne doit pas effacer le kilo, ni « pâté » viser « pâtes ». Règles :

1. **Fait** dans `entryMergeTargets` (`shared/reference/quantity.ts`, vecteurs `quantity/006`), appelé par
   `submit(entries:)` : les saisies d'une même phrase ne fusionnent jamais entre elles ; la cible se cherche parmi les
   articles présents **avant** la phrase, et un article ne sert de cible qu'une fois.
2. **Fait** dans `entryMergeTarget` (`shared/reference/quantity.ts`, vecteurs `quantity/005`), donc aussi pour la
   saisie au clavier : la cible a le même nom **accents compris** (`normalizeAccented` : casse, pluriel et mots vides
   ignorés, quantités du libellé gardées). Une saisie sans accent (« 2 creme ») vise le seul nom de la liste qui n'en
   diffère que par les accents ; s'il y en a deux (« pâtes », « pâté »), on ajoute un article.
3. **Fait** aussi : la quantité n'est remplacée que si l'article n'en a pas, ou une quantité vide, ou la **même unité**
   (« kilo » vaut « kg », « centilitre » vaut « cl ») ; sinon, on ajoute un article.

## 7. Interface

### 7.1 Le bouton

Dans le dock, à la place du « + » **quand le champ est vide** ; dès qu'on tape, le « + » revient. Le dock garde sa
largeur, la cible reste au même endroit sous le pouce, et le « + » ne sert de toute façon à rien sur un champ vide
(il est déjà désactivé sur Android). Même règle en mode courses. Pas de bouton micro si l'appareil ne sait pas faire
(§3), si la liste est en lecture seule, ou sous iOS < 26 (si Q4 = masquer).

### 7.2 États

| État | Ce qu'on voit | Ce qu'on entend / sent |
| --- | --- | --- |
| Repos | icône micro (`mic` / `Icons.Rounded.Mic`) | — |
| Première fois | demande d'autorisation système, précédée d'aucun écran maison | — |
| Préparation (modèle à télécharger) | panneau « Préparation de la dictée… », annulable | — |
| Écoute | panneau ouvert : transcription en direct, niveau sonore (barre statique si Mouvement réduit), bouton « Terminé » | retour haptique au début ; annonce « À l'écoute » |
| Relecture | une ligne par article proposé, avec quantité et rayon (pastille de couleur du rayon) ; toucher pour corriger, glisser / croix pour retirer ; « Ajouter 3 articles » | annonce « 3 articles proposés » |
| Rien compris | « Je n'ai rien entendu. » + « Réessayer » | haptique d'erreur |
| Autorisation refusée | le bouton reste ; un toucher ouvre une explication et « Ouvrir les réglages » | — |
| Hors ligne sans modèle | « La dictée n'est pas prête hors connexion. Utilisez la dictée du clavier. » | — |

L'écoute s'arrête après 2 s de silence ou 30 s au plus, ou sur « Terminé ». Toucher le bouton pendant l'écoute
l'arrête aussi.

### 7.3 Accessibilité

- Libellé « Dicter des articles », indice « Ouvre l'écoute ; dites plusieurs articles séparés par “et” ».
- VoiceOver / TalkBack parlent pendant l'écoute : on coupe l'annonce et on attend la fin du retour sonore avant
  d'ouvrir le micro ; « Terminé » reçoit le focus ; la relecture est une liste ordinaire, chaque ligne avec les
  actions « Modifier » et « Retirer ».
- Cibles de 44 pt / 48 dp, `ViewThatFits` / `isLargeText()` comme le dock actuel, Mouvement réduit et Contraste
  augmenté respectés.
- La dictée ne remplace jamais le clavier : le champ reste là.

### 7.3 bis Lot 3 (iOS) : choix de réalisation

- **Moteur** : `SpeechTranscriber` quand l'appareil le propose pour le français, sinon `DictationTranscriber`
  (`progressiveShortDictation`), tous deux sur l'appareil ; libellés de la liste et de l'historique passés en
  `contextualStrings`. Modèle absent : « Préparation de la dictée… » pendant `AssetInventory`, puis l'écoute ; échec
  du téléchargement ou langue non prise en charge : le message « hors connexion ».
- **Silences** : 2 s après la dernière parole, mais **8 s** avant la première (sinon la feuille se refermerait sur
  « Je n'ai rien entendu » avant qu'on ait commencé) ; 30 s au plus. VoiceOver actif : 1,2 s d'attente avant
  d'ouvrir le micro.
- **Feuille** non modale (`presentationBackgroundInteraction` jusqu'à `.medium`) : la liste reste lisible dessous.
  Fermer la feuille (croix, glisser) n'ajoute rien. Une autre feuille demandée dessous (appui long, « Partager »,
  erreur, fin de visite, accès perdu) ferme d'abord la dictée, puis s'ouvre : SwiftUI n'en présente qu'une.
- **Bornes** : chaque article dicté est coupé aux limites du serveur (libellé de 200 points de code, quantité de 50).
  « Terminé » touché avant l'ouverture du micro est retenu, et le micro n'est pas ouvert ; une fermeture pendant le
  démarrage du moteur le rend dès qu'il est ouvert. Le moteur est partagé : une nouvelle écoute attend que la
  précédente l'ait rendu, et le micro touché pendant que l'ancienne feuille part est ignoré. Sans entrée audio
  valide, ou sans conversion possible vers le format du transcripteur, l'écoute s'arrête (« Je n'ai rien entendu »).
- **Mode courses** : micro et « + » dans le champ (choix validé sur la maquette #262) ; les articles ajoutés prennent
  leur place estimée et sont mis en évidence ensemble (`highlightedItemIds`).
- **Faux moteur** `ScriptedTranscription` (Debug seulement), lancé par `PARCOURSES_TEST_DICTATION` : une phrase, ou
  `denied`, `nothing`, `offline`, `unsupported`, `download:<phrase>`.

### 7.3 ter Lot 4 (Android) : choix de réalisation

- **Module `:core:dictation`**, commun à l'écran Liste et au mode courses : moteur, modèle, panneau, manifeste
  (`RECORD_AUDIO`, `<queries>`, micro facultatif). Mêmes noms, états, textes et délais que le lot 3.
- **Moteur** : `DeviceTranscription`. `SpeechRecognizer.createOnDeviceSpeechRecognizer` seulement, jamais
  `createSpeechRecognizer`, qui peut passer par un service en ligne. Le service s'arrête après une courte pause : l'app
  relance l'écoute et ajoute les phrases, séparées par une virgule, jusqu'aux 2 s de silence.
- **Repli** : la dictée du système (`RecognizerIntent`), sans autorisation du micro pour l'app. C'est cette app-là qui
  écoute, selon ses propres règles ; Parcourses n'en reçoit que le texte, qui passe par la même relecture. Les libellés
  de la liste ne lui sont pas transmis. Il reste proposé si le téléchargement du français échoue.
- **« Ajouter » prend la place de « Terminé »** : il ne répond qu'après 0,5 s, pour qu'un double toucher ne valide rien.
- **Micro déjà refusé une fois** : le panneau dit à quoi il sert avant de redemander. Refus définitif : réglages.
- **Panneau non modal**, contre `ModalBottomSheet` au §3.3 : la liste derrière doit rester utilisable (maquette #262).
  Retour, glisser vers le bas et « Annuler » n'ajoutent rien ; une autre feuille, une erreur, la lecture seule ou la fin
  des courses le ferment. Une rotation garde l'écoute ; passer à une autre app l'arrête, la relecture
  attend, et le micro ne s'ouvre jamais derrière une autre app.
- **Écart avec iOS, TalkBack** : le volet est annoncé et lu en premier, mais « Terminé » ne prend pas le focus seul (§7.3).
- **Écart avec iOS en mode courses** : le « + » y est déjà dans le champ, le micro le remplace donc exactement.

### 7.4 Maquette

À produire par `product-designer` au premier lot UI (panneau d'écoute et de relecture, deux plateformes), après
validation des décisions du §9.

## 8. Autorisations, vie privée, stores

### 8.1 Textes de demande

- iOS `NSMicrophoneUsageDescription` : « Le micro sert seulement quand vous touchez le bouton de dictée, pour
  transformer votre voix en articles. Rien n'est enregistré. »
- iOS `NSSpeechRecognitionUsageDescription` : **seulement si** Q4 retient `SFSpeechRecognizer` sous iOS 18-25.
- Android `RECORD_AUDIO` (permission à l'exécution), demandée au premier toucher du micro, avec le même texte en
  explication si l'utilisateur a déjà refusé une fois. Pas de demande au lancement.

### 8.2 Ce qui quitte l'appareil

| Chemin | Audio | Texte |
| --- | --- | --- |
| iOS `SpeechAnalyzer` | reste sur l'appareil, jamais écrit sur disque | devient des articles (déjà déclarés) |
| iOS `SFSpeechRecognizer` (si Q4) | **envoyé à Apple** si la reconnaissance n'est pas sur l'appareil | idem |
| Android sur l'appareil | reste sur l'appareil | idem |
| Android `RecognizerIntent` | capté et traité par l'app de reconnaissance du système (Google), **jamais par Parcourses** | idem |
| Siri / App Shortcut | traité par Siri (Apple) ; l'app ne reçoit que le texte | idem |

### 8.3 Déclarations

- **App Store** (`docs/app-store-privacy.md`) : aucun type nouveau tant que l'audio ne quitte pas l'appareil par
  l'app ; les articles dictés sont du « Contenu utilisateur » déjà déclaré. `PrivacyInfo.xcprivacy` inchangé.
  App Intents et App Shortcuts ne demandent pas l'entitlement Siri (réservé à SiriKit).
- **Google Play** (`docs/play-data-safety.md`) : « *Collect means transmitting data from your app off a user's
  device* ». L'audio n'est pas transmis par l'app : rien à déclarer en « Audio ». `RECORD_AUDIO` apparaît dans la
  liste des autorisations de la fiche. **À confirmer** à la rédaction du lot : la lecture de l'aide Play sur le
  chemin `RecognizerIntent` (audio capté par une app système), à noter au §5 du document Play.
- **Page `/confidentialite/`** : un paragraphe « Dictée » (micro utilisé seulement à la demande, audio non conservé,
  traité sur l'appareil ou par le service de reconnaissance du système).
- Ajouter aux « Points à revoir » des deux documents : passer à une reconnaissance serveur ou à une IA en ligne pour
  le découpage changerait les réponses.

## 9. Options et questions

### Q1. Que fait le bouton micro ?

| Option | Pour | Contre |
| --- | --- | --- |
| **A. Relecture** (recommandée) : panneau d'écoute, puis liste des articles proposés, corrigibles, « Ajouter N articles » | gère le découpage multi-articles et les erreurs de reconnaissance ; un seul geste de validation | un toucher de plus |
| B. Remplit le champ : le texte dicté arrive dans le champ, on valide avec « + » | le plus simple | un seul article à la fois ; inutile face à la dictée du clavier |
| C. Ajout direct après le silence, avec « Annuler » pendant 5 s | le plus rapide à une main | une erreur de découpage écrit dans une liste partagée et notifie les autres membres avant qu'on la voie |

### Q2. Siri en première version ?

| Option | Contenu |
| --- | --- |
| **A. App Shortcut + Commande** (recommandée) | « Ajoute un article dans Parcourses » ou « Ajoute à ‹liste› dans Parcourses », Siri demande quoi, ajout en arrière-plan sans confirmation, Siri énumère ce qu'il a ajouté. Le même intent dans Raccourcis, le bouton Action et une Commande du Centre de contrôle |
| B. App Shortcut seul | sans Commande |
| C. Avec confirmation | Siri relit les articles et demande « Je les ajoute ? » avant d'écrire |
| D. Pas de Siri en v1 | bouton micro seulement |

**Liste visée** (proposé, quelle que soit l'option) : la liste nommée dans la phrase, sinon **la dernière liste
ouverte** (nouvelle préférence `lastOpenedListId`, dans le groupe d'apps sur iOS, DataStore sur Android, même nom des
deux côtés), sinon la seule liste, sinon Siri demande laquelle. Une liste en lecture seule est refusée avec un message.

### Q3. Android : jusqu'où pour l'assistant ?

| Option | Contenu |
| --- | --- |
| **A. Raccourci d'app maintenant, AppFunctions plus tard** (recommandée) | appui long sur l'icône → « Dicter des articles » ; ticket exploratoire AppFunctions / Gemini quand l'accès s'ouvre |
| B. Prototyper AppFunctions dès maintenant | inscription à la préversion Connected Apps, Android 16+, utilisable par des testeurs seulement |
| C. Bouton micro seul | rien côté assistant |

### Q4. iOS 18 à 25 : bouton micro ou pas ?

| Option | Contenu |
| --- | --- |
| **A. Pas de bouton sous iOS 26** (recommandée) | une seule implémentation, pas d'autorisation « Reconnaissance vocale », rien chez Apple ; la dictée du clavier reste |
| B. `SFSpeechRecognizer` sur l'appareil seulement | bouton si le français est disponible hors ligne sur l'appareil ; seconde implémentation, seconde autorisation |
| C. `SFSpeechRecognizer` avec serveur | bouton partout ; audio envoyé chez Apple, à mentionner dans la politique de confidentialité |

## 10. Décisions

Validées par l'utilisateur le 2026-12-07 : la recommandation est retenue sur les quatre questions.

1. **D1, bouton micro (Q1 = A).** Le bouton ouvre l'écoute puis une **relecture** : liste des articles proposés,
   corrigibles et retirables, validée par « Ajouter N articles ». Aucun ajout sans ce geste. Même comportement sur
   l'écran Liste et en mode courses. Le bouton prend la place du « + » quand le champ est vide (§7.1).
2. **D2, Siri (Q2 = A).** App Shortcut « Ajoute un article dans Parcourses » / « Ajoute à ‹liste› dans Parcourses » ;
   Siri demande les articles, l'ajout se fait en arrière-plan **sans confirmation**, et Siri énumère ce qu'il a
   ajouté. Le même intent est exposé dans Raccourcis, au bouton Action et en Commande du Centre de contrôle.
   Liste visée : nommée, sinon `lastOpenedListId`, sinon la seule liste, sinon Siri demande ; lecture seule refusée.
3. **D3, Android (Q3 = A).** Bouton micro + raccourci d'app « Dicter des articles ». Pas d'App Actions (anglais
   seulement). AppFunctions / Gemini dans un ticket exploratoire, à ouvrir quand Google ouvre l'accès.
4. **D4, iOS 18 à 25 (Q4 = A).** Pas de bouton micro sous iOS 26 ; la dictée du clavier reste.
   Pas de `SFSpeechRecognizer`, donc pas de `NSSpeechRecognitionUsageDescription`, et aucun audio envoyé par l'app.
5. **D5, découpage déterministe.** `SpokenEntrySplitter` à règles, partagé par vecteurs, sans IA générative en
   première version (§6.1).

## 11. Tests

| Quoi | Comment | Automatique |
| --- | --- | --- |
| Découpage, nombres en lettres, unités, articles, garde-fou « et » | vecteurs `shared/test-vectors/spoken-entry/`, lus par la référence TS, `DomainTests` (iOS) et `:core:categorizer` (Android), comme `quantity/` | oui, CI `shared`, `ios`, `android` |
| Écriture groupée : fusion, outbox, lecture seule, place estimée en mode courses | tests de modèle avec dépôts en mémoire | oui |
| Panneau : états, relecture, retrait, correction | moteur de reconnaissance derrière un protocole / interface `SpeechTranscription` ; faux moteur injecté par argument de lancement (XCUITest) et en test Compose, qui « dit » une phrase donnée | oui |
| Accessibilité du panneau | `ParcoursesAccessibilityUITests`, tests Compose sémantiques, lint Accessibilité | oui |
| App Intent : liste visée, ajout, refus en lecture seule, phrase de réponse | test unitaire de `perform()` avec magasin en mémoire | oui |
| Reconnaissance réelle en français, accents, bruit de magasin, hors ligne (mode avion), téléchargement du modèle, refus puis accord d'autorisation | recette sur iPhone (iOS 26 et 27) et sur deux Android (API 33+ avec modèle, API ≤ 32 avec `RecognizerIntent`) | non |
| Siri, bouton Action, Commande, raccourci d'app Android | recette sur appareil (Siri ne se teste pas en simulateur de façon fiable) | non |
| VoiceOver / TalkBack pendant l'écoute | recette sur appareil | non |

## 12. Découpage proposé

| Lot | Contenu | Dépend de | Estimation |
| --- | --- | --- | --- |
| 1. Partagé | `SpokenEntrySplitter` : spécification, référence TS, vecteurs ; ports Swift (`Domain`) et Kotlin (`:core:categorizer`) avec tests de vecteurs | — | ~1,5 j |
| 2. Maquette | panneau d'écoute et de relecture, bouton qui alterne micro / « + », deux plateformes | décisions | ½ j |
| 3. iOS dictée | `SpeechAnalyzer`, protocole `SpeechTranscription` + faux moteur, panneau, `submit(entries:)` sur l'écran Liste et le mode courses, autorisation micro, tests, déclarations et page confidentialité | 1, 2 | ~2,5 j |
| 4. Android dictée | `SpeechRecognizer` sur l'appareil + repli `RecognizerIntent`, `<queries>`, `RECORD_AUDIO`, même panneau, `submit(entries:)`, tests, Play | 1, 2 | ~2,5 j |
| 5. iOS Siri | `lastOpenedListId`, `ShoppingListEntity`, `AddItemsIntent` (arrière-plan), `AppShortcutsProvider`, Commande, tests | 1 (pas 3) | ~2 j |
| 6. Android raccourci | `lastOpenedListId`, raccourci d'app « Dicter des articles » qui ouvre la liste avec l'écoute lancée | 4 | ½ j |
| 7. Exploratoire | AppFunctions / Gemini (Android 16) ; domaine Rappels (iOS 27) | — | à cadrer |

Les lots 3 et 4 avancent en parallèle ; le lot 5 peut partir dès le lot 1. Chaque lot fait l'objet d'une PR, avec
`SYNC.md` à jour (`SpokenEntrySplitter`, `SpeechTranscription`, `submit(entries:)`, `lastOpenedListId`).

## 13. Sources (lues le 2026-12-07)

- Apple — [SpeechAnalyzer](https://developer.apple.com/documentation/speech/speechanalyzer),
  [SpeechTranscriber](https://developer.apple.com/documentation/speech/speechtranscriber),
  [DictationTranscriber](https://developer.apple.com/documentation/speech/dictationtranscriber),
  [AssetInventory](https://developer.apple.com/documentation/speech/assetinventory),
  [CaptureInputSequenceProvider](https://developer.apple.com/documentation/speech/captureinputsequenceprovider),
  [Asking permission to use speech recognition](https://developer.apple.com/documentation/speech/asking-permission-to-use-speech-recognition),
  [SFSpeechRecognizer](https://developer.apple.com/documentation/speech/sfspeechrecognizer).
- Apple — [HIG App Shortcuts](https://developer.apple.com/design/human-interface-guidelines/app-shortcuts),
  [Adding parameters to an app intent](https://developer.apple.com/documentation/appintents/adding-parameters-to-an-app-intent),
  [IntentModes](https://developer.apple.com/documentation/appintents/intentmodes),
  [Domaine Rappels](https://developer.apple.com/documentation/appintents/app-schema-domain-reminders),
  [ToolIntent](https://developer.apple.com/documentation/appintents/toolintent),
  [Siri AI Developer Preview](https://developer.apple.com/documentation/appintents/siri-ai-developer-preview),
  [Siri AI, nouvelles langues (oct. 2026)](https://www.apple.com/newsroom/2026/10/siri-ai-is-available-in-more-languages-starting-today/),
  [Apps par défaut](https://support.apple.com/en-us/121430),
  [Dicter du texte](https://support.apple.com/guide/iphone/dictate-text-iph2c0651d2/ios).
- Android — [SpeechRecognizer](https://developer.android.com/reference/android/speech/SpeechRecognizer),
  [RecognizerIntent](https://developer.android.com/reference/android/speech/RecognizerIntent),
  [ML Kit GenAI Speech Recognition](https://developers.google.com/ml-kit/genai/speech-recognition/android),
  [UPDATE_ITEM_LIST](https://developer.android.com/reference/app-actions/built-in-intents/productivity/update-item-list),
  [App Actions](https://developer.android.com/develop/devices/assistant/overview),
  [AppFunctions](https://developer.android.com/ai/appfunctions),
  [Connected apps](https://developer.android.com/ai/appfunctions/create-manage-connected-apps),
  [Gemini et les notes / listes](https://support.google.com/gemini/answer/15230597?hl=en&co=GENIE.Platform%3DAndroid),
  [Gemini et les tâches](https://support.google.com/gemini/answer/15230285).

**Non vérifié dans la documentation** (à confirmer en recette ou au lot) : liste officielle des langues de
`SpeechTranscriber` (on teste à l'exécution), interdiction explicite d'un `String` libre dans une phrase d'App
Shortcut (déduite du HIG), prise en compte de `shortcuts.xml` par Gemini, disponibilité du français sur l'appareil
pour le reconnaisseur Android (on teste avec `checkRecognitionSupport`).
