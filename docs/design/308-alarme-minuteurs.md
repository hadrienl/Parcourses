# Alarme, sonnerie et widget des minuteurs · #308

Conception validée le 22 décembre 2026 (décisions en §5). Suite de #229 (`recipe-step-timers.md`), dont les règles de démarrage et d'annulation ne changent pas. Maquette : `design/308-alarme-minuteurs.html`. Sonneries : `design/308/`.

Repères : **[V]** vérifié dans une documentation officielle le 22 décembre 2026, **[S]** supposé ou rapporté par des tiers, à essayer sur un vrai téléphone.

## Ce que je propose

| Sujet | iOS 26 et plus | iOS 18 | Android 8 à 17 |
| --- | --- | --- | --- |
| Alarme | AlarmKit, un minuteur système par étape | Notification avec la sonnerie choisie ; vraie boucle seulement app ouverte | `setAlarmClock` et sonnerie en boucle sur le volume des alarmes |
| Mode silencieux | Sonne [V] | Muet, sauf app ouverte | Sonne [S] |
| Widget à plusieurs minuteurs | Bouton « Suivant », liste en grande taille | Idem | Défilement automatique, liste en grande taille |
| Sonnerie | Six au choix | Six au choix | Six au choix |

## État du code avant #308

- **iOS** (cible 18.0) : `RecipeStepNotifications.swift` programme une notification par UUID, son par défaut. Les minuteurs sont enregistrés avec les coches (`RecipeProgress`).
- **iOS, widgets** : l'extension `ParcoursesWidgets` ne contient que la Live Activity des courses. L'App Group existe déjà des deux côtés. Aucun widget d'écran d'accueil.
- **Android** (minSdk 26, targetSdk 36) : `RecipeStepNotifications.kt` utilise `setExactAndAllowWhileIdle` avec `SCHEDULE_EXACT_ALARM`, ou une alarme approximative si l'accès manque. Le récepteur contrôle l'échéance, puis publie sur le canal `recipe_step_timer`. Les échéances sont reprogrammées après un redémarrage. Aucun widget.
- **Toucher l'alerte** ouvrait l'app sans viser la recette ; #243 l'a réglé depuis. Tout ce qui suit reprend sa destination (recette, étape, compte), sans second mécanisme.

## 1. Alarme

### Comportement commun

- Un minuteur, une alarme, avec l'UUID déjà enregistré. Elle affiche la recette et l'étape, « Arrêter » et « Ouvrir la recette ». Les deux boutons coupent le son.
- « Ouvrir la recette » suit la règle validée dans #243 : la recette s'ouvre par-dessus les courses, sans les arrêter.
- Décocher l'étape, « Recommencer », retirer le plat, changer l'étape ou se déconnecter annule l'alarme, même en train de sonner. « Arrêter » laisse l'étape cochée et « Terminé ».
- Changer de sonnerie vaut aussi pour les minuteurs en cours.
- À la mise à jour de l'app, les minuteurs en cours sont reprogrammés et leurs anciennes notifications retirées.

### iOS 26 et plus : AlarmKit

- L'alarme passe outre le mode silencieux et les modes de concentration ([Apple](https://developer.apple.com/documentation/alarmkit/scheduling-an-alarm-with-alarmkit)) [V]. Le système la présente, app ouverte, en arrière-plan ou fermée.
- Autorisation dédiée, demandée au premier minuteur, avec `NSAlarmKitUsageDescription` obligatoire ([Apple](https://developer.apple.com/documentation/bundleresources/information-property-list/nsalarmkitusagedescription)) [V].
- « Arrêter » est fourni par le système ; « Ouvrir la recette » est le second bouton, de type `custom` [V]. Son action n'est disponible qu'après le premier déverrouillage ([Apple](https://developer.apple.com/documentation/alarmkit/alarmmanager/alarmconfiguration)) [V].
- Le mode minuteur **impose une Live Activity** de décompte dans l'extension, sinon l'alarme peut être supprimée sans sonner [V]. On gagne donc aussi le décompte sur l'écran verrouillé et dans la Dynamic Island. Il propose « Arrêter le minuteur », sans pause : #229 n'en a pas.
- Son : fichier du bundle ou de `Library/Sounds` ([WWDC25, session 230](https://developer.apple.com/videos/play/wwdc2025/230/)) [V]. Je retiens le bundle, car des développeurs signalent des échecs avec `Library/Sounds` [S].
- **Point ouvert :** la répétition d'un son personnalisé n'est pas documentée. Des développeurs rapportent une lecture unique ([fil 807752](https://developer.apple.com/forums/thread/807752)), un autre une boucle [S]. Nos fichiers dureront 28 s pour couvrir les deux cas. C'est le premier essai à faire sur iPhone, avant le reste du lot 1.
- Le volume suivrait celui de la sonnerie du téléphone, sans réglage possible par l'app ([forum](https://developer.apple.com/forums/thread/821315)) [S].
- Le nombre d'alarmes n'a pas de limite publiée, mais `maximumLimitReached` existe ([Apple](https://developer.apple.com/documentation/alarmkit/alarmmanager/alarmerror/maximumlimitreached)) [V]. Dans ce cas, repli sur la notification pour ce minuteur.

### iOS 18 : ce qui diffère

Pas d'AlarmKit [V]. Une notification accepte un son de moins de 30 s, en IMA4 dans un fichier CAF par exemple ; au-delà, le système joue le son par défaut ([Apple](https://developer.apple.com/documentation/usernotifications/unnotificationsound)) [V].

- **App fermée ou en arrière-plan :** la sonnerie joue une fois, 28 s, et reste muette en mode silencieux ou de concentration. Je propose deux rappels, à 30 s et 60 s, retirés dès qu'on arrête. Ce n'est pas une vraie alarme, et le réglage le dit.
- **App ouverte :** la sonnerie boucle dans l'app jusqu'à « Arrêter », y compris en mode silencieux [S]. Si l'app n'est ouverte qu'après la fin, elle ne boucle qu'à partir du rappel suivant ; passé 60 s, il n'y en a plus.
- Les alertes critiques passeraient outre le silencieux, mais exigent un accord spécial d'Apple : écartées.

### Android

- **Heure :** `setAlarmClock`. Le système ne décale jamais ces alarmes et sort de veille pour elles ([Android](https://developer.android.com/develop/background-work/services/alarms)) [V].
- **Autorisation :** garder `SCHEDULE_EXACT_ALARM`, refusée par défaut sur les installations récentes d'Android 14 et plus ([Android](https://developer.android.com/about/versions/14/changes/schedule-exact-alarms)) [V]. `USE_EXACT_ALARM` éviterait la demande, mais Google Play le réserve aux apps dont l'alarme, le minuteur ou le calendrier est le cœur ([Google Play](https://support.google.com/googleplay/android-developer/answer/16558241)) [V]. Pour une app de courses et de recettes, le risque de refus est réel : je l'écarte.
- **Son :** un service au premier plan joue le fichier en boucle avec l'usage « alarme », sur un canal silencieux `recipe_timer_alarm`.
  - Le son d'un canal ne peut plus changer après sa création ([Android](https://developer.android.com/develop/ui/views/notifications/channels)) [V]. Jouer le son nous-mêmes évite un canal par sonnerie.
  - Une alarme exacte autorise le démarrage du service en arrière-plan ([Android](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)) [V]. Le type `systemExempted` est ouvert aux apps qui ont l'accès aux alarmes exactes ([Android](https://developer.android.com/develop/background-work/services/fgs/service-types)) [V] ; il se déclare dans la Play Console.
  - Android 17 restreint le son en arrière-plan, sauf avec cet accès et l'usage « alarme » ([Android](https://developer.android.com/about/versions/17/changes/bg-audio)) [V].
  - Volume des alarmes à zéro, ou mode Ne pas déranger qui bloque les alarmes : vibration ou affichage seuls [S].
- **Plein écran, téléphone verrouillé :** `USE_FULL_SCREEN_INTENT`. Depuis Android 14, Google Play ne l'accorde d'office qu'aux apps d'alarme ou d'appel ; les autres demandent l'accord de l'utilisateur et remplissent une déclaration ([Google Play](https://support.google.com/googleplay/android-developer/answer/13392821)) [V]. Je le propose en option, dans les réglages. Sans lui, la sonnerie est la même et l'alarme s'affiche en notification avec ses deux boutons.
- **Durée :** arrêt automatique après 5 minutes, puis notification silencieuse « Terminé à 19:42 ».

### Cas particuliers

| Cas | iOS 26 et plus | iOS 18 | Android |
| --- | --- | --- | --- |
| Plusieurs fins proches | Une alarme par minuteur ; l'enchaînement est géré par le système [S] | Une notification par minuteur | Une seule sonnerie, une ligne et un « Arrêter » par minuteur ; silence quand tout est arrêté |
| Autorisation d'alarme refusée | Notification comme sur iOS 18, avec explication et lien vers les réglages | Sans objet | Notification actuelle, parfois en retard, avec explication et lien |
| Notifications refusées | L'alarme sonne quand même [S] | Décompte dans la recette seulement, message actuel | La sonnerie joue, mais la notification est masquée [S] : message dans la recette |
| Téléphone redémarré | L'alarme est conservée, selon une réponse d'Apple lue seulement en extrait de recherche [S] | Notification conservée [S] | Les alarmes sont effacées [V], puis reprogrammées après le démarrage. Je suppose le premier déverrouillage nécessaire [S] |
| Fin pendant l'arrêt du téléphone | Géré par le système, à essayer [S] | À essayer [S] | Au retour, notification silencieuse « Terminé à … » si la fin date de moins d'une heure |
| App arrêtée de force | Alarme conservée [S] | Notification conservée [S] | Alarmes annulées jusqu'à la réouverture [S] |

## 2. Widget d'écran d'accueil

Il montre la recette, l'étape et le temps restant, en commençant par la fin la plus proche. Le toucher ouvre la recette à cette étape. Un minuteur fini affiche « Terminé » jusqu'à son arrêt, 10 minutes au plus. Sans minuteur, il explique comment en lancer un et ouvre Menus. Se déconnecter le vide.

### Ce qui défile vraiment

**iOS.** Un widget est rendu par le système à partir d'une suite d'états datés : pas de geste de défilement ni d'animation continue. Apple demande des états espacés d'au moins 5 minutes environ, et 40 à 70 rechargements par jour ([Apple](https://developer.apple.com/documentation/widgetkit/keeping-a-widget-up-to-date)) [V]. Le décompte, lui, avance seul ([Apple](https://developer.apple.com/documentation/widgetkit/displaying-dynamic-dates)) [V].

- **Proposé :** un bouton « Suivant » qui fait glisser le minuteur suivant. Les boutons sont permis dans les widgets ([Apple](https://developer.apple.com/documentation/widgetkit/adding-interactivity-to-widgets-and-live-activities)) et ce rechargement ne compte pas dans le quota [V]. La grande taille liste jusqu'à quatre minuteurs, puis « et 2 autres ».
- **À essayer dans le lot 3 :** une alternance automatique chaque minute. Elle va plus vite que la recommandation d'Apple ; on ne la garde que si elle tient sur un vrai téléphone.

**Android.** `AdapterViewFlipper` est admis dans un widget ([Android](https://developer.android.com/develop/ui/views/appwidgets/collections)) et possède une lecture automatique à intervalle réglable ([Android](https://developer.android.com/reference/android/widget/AdapterViewFlipper)) [V].

- **Proposé :** défilement automatique toutes les 6 secondes en petite et moyenne taille, avec « Suivant », et liste à faire défiler au doigt en grande taille. Le rendu dépend du lanceur : à essayer sur Pixel et Samsung [S].
- `Chronometer` décompte sans réveiller l'app ([Android](https://developer.android.com/reference/android/widget/RemoteViews)) [V]. Une barre de progression n'avancerait pas seule : pas de barre sur Android, contrairement à iOS.
- Écrit en `RemoteViews`. Le défilement par crans de Glance demande Android 17 et une version alpha ([Android](https://developer.android.com/develop/ui/compose/glance/build-ui)) [V] : écarté.

L'app écrit un court résumé des minuteurs à chaque changement, dans l'App Group sur iOS. Le widget ne lit que ce résumé, sans réseau.

## 3. Sonneries

Six sons synthétisés par `design/308/generer_sons.py`, sans échantillon extérieur. Source et auteur : ce dépôt, projet Parcourses. Licence : aucun droit de tiers, donc distribution libre dans l'app.

| Son | Caractère | Niveau | Crête |
| --- | --- | --- | --- |
| Minuterie (par défaut) | Timbre mécanique, deux salves | -9,6 LUFS | -2,5 dBFS |
| Clochette du passe | Deux coups nets | -10,3 LUFS | -3,0 dBFS |
| Triangle du dîner | Roulement puis grand coup | -9,8 LUFS | -2,5 dBFS |
| Bouilloire | Sifflet qui monte et tremble | -10,2 LUFS | -5,0 dBFS |
| Casserole | Rythme à la cuillère en bois | -9,7 LUFS | -1,7 dBFS |
| Verres | Petite mélodie claire | -9,5 LUFS | -2,0 dBFS |

- **Contrôlé par outils** (`ffprobe`, `ebur128`, `afinfo`) : WAV mono 44,1 kHz 16 bits, 4,000 s exactement. Les résonances de fin sont repliées au début ; l'écart au raccord ne dépasse jamais les attaques du son lui-même. Deux générations donnent des fichiers identiques.
- **Formats de livraison essayés :** CAF IMA4 de 28,0 s pour iOS (660 Ko par son, environ 4 Mo pour six) et OGG Vorbis de 4 s pour Android, bouclé par le lecteur (44 à 103 Ko).
- **Écoute :** validés par l'utilisateur depuis la maquette. Reste le haut-parleur d'un téléphone.

Si un son synthétique déçoit, ces enregistrements sont en CC0, licence lue sur leur page d'origine le 22 décembre 2026. Je ne les ai ni téléchargés ni écoutés. Freesound demande un compte, et BigSoundBank interdit le téléchargement par un robot : le fichier serait à récupérer à la main.

- [Bell, egg timer](https://freesound.org/people/knufds/sounds/490326/), knufds
- [Kitchen Timer Ring](https://freesound.org/people/Qvantor/sounds/882927/), Qvantor
- [Service bell louder](https://freesound.org/people/Squidems/sounds/709925/), Squidems
- [kettle whistles as water boils](https://freesound.org/people/mycompasstv/sounds/456996/), mycompasstv
- [Timer n° 927](https://bigsoundbank.com/timer-s0927.html), Joseph Sardin

**Réglage :** Compte, « Minuteries » (#336), et un lien depuis un minuteur en cours. Une liste à choix unique, avec un bouton d'écoute par son. Le choix reste sur l'appareil. L'écran montre aussi l'état des autorisations.

## 4. Lots

| Lot | Contenu | Dépend de |
| --- | --- | --- |
| 0 | Essai jetable sur iPhone et Android réels : boucle du son AlarmKit, redémarrage, mode silencieux, défilement du widget Android | Validation |
| 1a | Alarme iOS : AlarmKit, Live Activity de décompte, repli iOS 18, sonnerie Minuterie | 0, #243 |
| 1b | Alarme Android : `setAlarmClock`, service, notification, plein écran en option, déclarations Google Play | 0, #243 |
| 2 | Six sonneries et réglage, iOS et Android | 1a, 1b |
| 3 | Widget, iOS et Android | #243 ; indépendant du lot 2 |

Chaque lot met à jour `SYNC.md`. La recette sur vrais téléphones couvre : écran verrouillé, mode silencieux, Ne pas déranger, app fermée, deux fins à moins d'une minute, décoche pendant la sonnerie, redémarrage, autorisations refusées, VoiceOver et TalkBack.

## 5. Décisions du 22 décembre 2026

L'utilisateur a validé la maquette et les cinq premiers points, puis ajouté le sixième :

1. **Widget iOS :** bouton « Suivant ». L'alternance automatique chaque minute n'est pas faite.
2. **iOS 18 :** app fermée, une notification de 28 s et deux rappels, muets en mode silencieux.
3. **Plein écran Android :** en option, désactivé par défaut. Déclarations à faire : `docs/play-declarations-308.md`.
4. **Sonneries :** les six, Minuterie par défaut.
5. **Arrêt automatique sur Android :** après 5 minutes.
6. **Contenus sensibles, Android :** si le téléphone les masque sur l'écran verrouillé, l'alarme dit seulement « Minuteur terminé », sans plat ni étape, en notification comme en plein écran, et pour TalkBack. Le détail revient au déverrouillage. Sinon, rien ne change. La notification utilise la version publique d'Android ; le plein écran lit le réglage du téléphone, celui du canal et la règle d'une entreprise (`RecipeAlarmPrivacy`). Il relit l'état du verrou toutes les demi-secondes tant qu'il est visible : verrouillé de nouveau écran allumé, le détail disparaît en une demi-seconde au plus. Sur iPhone, aperçus masqués, la notification de repli (iOS 18, ou alarmes refusées) dit aussi « Minuteur terminé » à la place du texte du système.
7. **Aperçus masqués, alarme d'iOS 26 et plus** (décision du coordinateur, réversible) : aperçus sur « Jamais », l'alarme dit « Minuteur terminé » et le décompte « Minuteur de recette », sans plat ni étape. « Toujours » et « Si déverrouillé », réglage par défaut de beaucoup d'iPhone : le plat et l'étape restent, car le système ne sait pas les montrer au déverrouillage. Le réglage est relu à chaque pose et à chaque retour dans l'app (`RecipeAlarm.hidesRecipe`). **Limite :** changé pendant un minuteur, il ne vaut qu'une fois Parcourses rouverte.
8. **Widget iOS, téléphone verrouillé :** le plat et l'étape sont masqués si l'iPhone masque le contenu des widgets, comme pour les courses ; le temps restant est toujours affiché.

**Demande d'autorisation des alarmes sans réponse**, iOS 26 et plus : si les notifications sont déjà permises, l'une d'elles couvre le minuteur, puis l'alarme la remplace. Fini avant la réponse, le minuteur ainsi signalé ne sonne pas une seconde fois.

**Limite, iPhone sans alarme du système** (iOS 18, ou alarmes refusées), app ouverte : le bandeau « Arrêter » est visible dans les onglets, la recette, le mode courses, et les feuilles Minuteries et Connexion. Les autres feuilles (choix du magasin, partage, dictée, navigateur d'agent et son approbation…) le cachent. Toucher la notification, l'écarter ou choisir « Arrêter » dessus coupe aussi le son, sans fermer la feuille : fermer l'approbation d'un agent rendrait sa demande.

**Limite, navigateur d'agent ouvert sans demande affichée :** « Ouvrir la recette » sur l'alarme, ou un minuteur touché dans le widget, le ferme. Pendant une approbation ou l'attente de la connexion, la recette attend.

Écarts de réalisation : sons en WAV sur Android, l'encodeur Vorbis disponible ajoutant un blanc au raccord ; `ViewFlipper` à la place d'`AdapterViewFlipper`, sans service à écrire ; avant Android 12, la grande taille montre quatre minuteurs puis « et N autres ».

## 6. Android : autorisation de l'alarme (26 décembre 2026)

Constaté sur un Samsung sous Android 17 : sans accès aux alarmes exactes, l'alerte d'un minuteur n'est arrivée qu'à la réouverture de l'app. Android l'avait décalée de 3 minutes, puis Samsung l'a retenue, app gelée. L'utilisateur a validé une fenêtre au premier minuteur, plutôt que `USE_EXACT_ALARM` (§1, Autorisation).

- **Un seul parcours, une fois :** les notifications, puis aussitôt l'alarme, jamais deux questions des recettes à la fois. Les textes disent que la seconde autorisation est celle qui fait sonner : à l'essai, accepter les notifications avait laissé croire que tout était prêt. Le minuteur est déjà lancé et le reste.
- **Refus, ou retour sans rien activer :** la fenêtre ne revient pas. La recette et « Minuteries » disent que le minuteur ne sonnera pas, avec le réglage.
- **Accès accordé :** les minuteurs en cours deviennent de vraies alarmes, au signal d'Android ou au retour dans l'app.
- **Alerte retenue plus de 5 minutes, accès accordé entre-temps :** « Terminé à … » sans sonner. Sans accès : la notification ordinaire, même en retard.
- **Accès retiré :** Android ferme l'app et efface ses alarmes ; elles sont reposées à la réouverture.
- **Essai du 26 décembre 2026 :** sur ce Samsung, accès accordé à la main, l'utilisateur confirme que l'alarme fonctionne. Reste à essayer : la fenêtre elle-même, et un minuteur de 30 minutes téléphone verrouillé, assez long pour que l'app soit gelée.
