# Minuteurs d’étape · #229

## Comportement commun

Une nouvelle coche lance au plus un minuteur pour l’étape. Une coche déjà présente à l’ouverture ne démarre rien. La durée concerne l’étape entière et ne varie pas avec le nombre de parts.

- Les deux applications détectent une durée française explicite en chiffres et unités d’heure, minute et seconde. « 45 min » et « 1 h 20 min » démarrent un minuteur. Les unités contiguës, dans l’ordre décroissant et séparées seulement par des espaces, forment une seule durée.
- Avec plusieurs durées textuelles distinctes ou une fourchette comme « 5 à 10 min », la coche fonctionne seule. Les expressions telles que « une demi-heure », « 1h30 » ou « jusqu’à coloration » restent dans le texte.
- Le résolveur accepte déjà une durée ISO 8601 positive, prioritaire sur le texte. Le raccordement au champ facultatif `HowToStep.timeRequired` attend le contrat et les modèles de #180. Une durée structurée pourra lever les ambiguïtés du texte. Les fractions de seconde sont arrondies à la seconde supérieure et la limite est de 100 heures.
- Décocher retire l’échéance et annule l’alerte de cette mise en route. Recocher crée une nouvelle échéance complète avec un nouvel identifiant.
- « Recommencer » retire toutes les échéances de la recette et annule leurs alertes. L’action existante « Annuler » restaure les coches seules.

## État local et affichage

La durée, l’échéance absolue et l’UUID du lancement sont enregistrés avec les coches, par compte, entrée, révision et indice d’étape. Les recettes déjà cochées restent lisibles. La déconnexion, le remplacement d’une révision et la suppression d’une entrée annulent les minuteurs concernés. Les états expirés restent visibles tant que la coche existe.

Le compte de la session sur l’appareil permet de relire le dernier calendrier reçu si la validation réseau de la session échoue. La progression se recalcule à partir de l’échéance enregistrée, y compris sans réseau et sans autorisation de notifier. La barre affiche le temps restant, puis « Terminé ». Elle expose une valeur lisible en toutes lettres et reste distincte de la case, sans annonce automatique à chaque seconde.

## iOS

`UNUserNotificationCenter` programme une demande par UUID, avec nom de recette, numéro et texte d’étape. Le premier lancement demande l’autorisation quand son statut est indéterminé. Le délégué permet aussi la présentation au premier plan. La décoche et la remise à zéro retirent les demandes en attente et les notifications déjà livrées. Si l’enregistrement asynchrone d’une demande finit après son annulation, l’adaptateur supprime à nouveau cette demande.

Une autorisation accordée après un refus ne reprogramme pas rétroactivement les minuteurs iOS déjà lancés. Recocher en crée un nouveau.

## Android

Le minuteur réutilise la demande d’autorisation de notification de #225 et dispose de son propre canal. Un `PendingIntent` par UUID réveille le récepteur, qui vérifie que l’échéance existe toujours, correspond à l’UUID reçu et est atteinte avant de publier. La décoche et la remise à zéro annulent le `PendingIntent` et retirent la notification du même UUID.

- Avec l’accès aux alarmes exactes, l’app utilise `setExactAndAllowWhileIdle`. Sur Android 12 et ultérieur, l’accès spécial `SCHEDULE_EXACT_ALARM` peut manquer. Android 14 et ultérieur le refusent par défaut pour la plupart des nouvelles installations concernées.
- Sans cet accès, `setAndAllowWhileIdle` peut livrer en retard. La recette affiche le retard possible et ouvre les réglages système des alarmes. Le décompte à l’écran reste calculé à partir de l’échéance.
- Même les alarmes exactes de ce type peuvent être regroupées, retardées ou réordonnées. Android indique un intervalle d’environ une minute entre réveils en usage normal, potentiellement bien plus long en veille prolongée. Deux échéances proches restent indépendantes dans l’app. Leur ordre et leur ponctualité de livraison restent soumis au système.
- Les échéances futures sont reprogrammées au démarrage de l’app, après redémarrage de l’appareil, mise à jour de l’app ou nouvel octroi de l’accès exact. Android annule les alarmes exactes lors d’une révocation. L’app doit être relancée pour reprogrammer les échéances futures en mode différable. Une échéance passée pendant l’arrêt reste « Terminé » à la reprise.

## Vérification d’intégration

Sur simulateur iOS 27.2, le scénario UI relance l’app avec un échec réseau simulé, vérifie les valeurs accessibles des deux barres et décoche une étape. Les tests de dépôt couvrent la sauvegarde et l’annulation par identifiant. Sous Robolectric, le récepteur Android refuse une livraison obsolète, retire les alertes et laisse l’état « Terminé » disponible après refus de l’autorisation. Les tests Compose vérifient les barres et leurs valeurs accessibles.

À compléter sur appareils physiques, notamment pour la livraison écran verrouillé, Doze et l’écoute réelle.

- Cocher « Enfourner 45 min », puis « Repos 10 min ». Vérifier les deux barres indépendantes et l’identification de la recette et de l’étape dans chaque notification.
- Décocher le repos, recocher, puis laisser passer l’ancienne échéance. Seule la nouvelle demande reste valable. Remettre ensuite à zéro et vérifier l’absence de demande planifiée et d’alerte résiduelle.
- Répéter en arrière-plan et écran verrouillé, puis hors ligne avec les notifications refusées. Tuer puis relancer l’app et vérifier le temps restant ou « Terminé ».
- Avec VoiceOver et TalkBack, vérifier la case, la valeur de la progression et l’état terminé. Tester aussi les recettes historiques, les durées ambiguës, une étape sans durée et les plus grandes tailles de texte.

[Ticket #229](https://github.com/hadrienl/Parcourses/issues/229) · [Notifications locales Apple](https://developer.apple.com/documentation/usernotifications/scheduling-a-notification-locally-from-your-app) · [Accès Android aux alarmes exactes](https://developer.android.com/about/versions/14/changes/schedule-exact-alarms) · [Politique de livraison d’AlarmManager](https://developer.android.com/reference/android/app/AlarmManager)
