# Minuteurs d’étape · #229

## Comportement commun

Une nouvelle coche lance au plus un minuteur pour l’étape. Une coche déjà présente à l’ouverture ne démarre rien. La durée concerne l’étape entière et ne varie pas avec le nombre de parts.

- Un `timeRequired` positif et lisible a priorité. Les fractions de seconde sont arrondies à la seconde supérieure et la limite est de 100 heures.
- Sans durée structurée utilisable, détecter une durée française explicite en chiffres et unités d’heure, minute et seconde. « 45 min » et « 1 h 20 min » démarrent un minuteur. Les unités contiguës, dans l’ordre décroissant et séparées seulement par des espaces, forment une seule durée.
- Avec plusieurs durées textuelles distinctes ou une fourchette comme « 5 à 10 min », la coche fonctionne seule. Un `timeRequired` publié par #180 tranche cette ambiguïté. Les expressions telles que « une demi-heure », « 1h30 » ou « jusqu’à coloration » restent dans le texte.
- Décocher retire l’échéance et annule l’alerte de cette mise en route. Recocher crée une nouvelle échéance complète avec un nouvel identifiant.
- « Recommencer » retire toutes les échéances de la recette et annule leurs alertes. L’action existante « Annuler » restaure les coches seules. Un minuteur annulé ne repart pas implicitement.

## État local et affichage

Utiliser la clé compte, entrée, révision, indice d’étape. Garder la durée et l’échéance absolue avec un UUID par lancement. Persister cet état localement avec les coches dans la même mutation, en traitant les anciennes entrées comme sans minuteurs. Les états expirés restent visibles tant que la coche existe. Rafraîchir à l’écran et au retour au premier plan à partir de l’horloge, y compris sans réseau et sans autorisation de notifier. Une révision remplacée, une entrée supprimée ou un compte quitté invalide ses minuteurs.

La ligne cochée affiche une barre et le temps restant, puis « Terminé ». Exposer la durée restante en toutes lettres comme valeur accessible de la progression, sans annonce à chaque seconde. Garder la case comme commande indépendante. Vérifier la lisibilité avec les plus grandes tailles de texte et l’absence de dépendance à la couleur ou à l’animation.

Annuler par UUID et retirer une alerte déjà affichée pour cet UUID lors d’une décoche ou d’une remise à zéro. Sérialiser les mutations et la programmation. Si la programmation asynchrone finit après une annulation, supprimer à nouveau la demande correspondante. Sur Android le récepteur vérifie aussi que l’UUID reçu correspond toujours à l’échéance courante avant de publier.

## Raccordement iOS

`RecipeDetail` et `RecipeProgressStore` sont présents via #195. La #180 doit livrer le champ facultatif dans `MenuStep` et le contrat serveur. Le dépôt local, l’adaptateur `UNUserNotificationCenter` et la barre SwiftUI peuvent avancer indépendamment. Programmer un `UNNotificationRequest` par UUID, avec nom de recette, numéro et texte d’étape. Assurer la présentation au premier plan via le délégué, demander l’autorisation au premier lancement pertinent et retirer les notifications en attente et livrées par identifiant.

## Raccordement Android

`RecipeCooking` / `RecipeProgressStore` sont présents via #194. Le modèle de détail construit actuellement les étapes à partir du texte seul. Le raccordement doit consommer la durée facultative fournie par #180. Le dépôt, la progression Compose, le canal de fin de minuteur et le récepteur peuvent démarrer avant ce raccordement.

Réutiliser le flux d’autorisation de notification de #225. WorkManager sert aux rappels du calendrier et accepte un retard. Pour les minuteurs, utiliser AlarmManager avec accès aux alarmes exactes lorsqu’il est accordé, et une alarme différable sinon. Afficher la possibilité d’un retard si cet accès manque. Éviter la permission Play réservée aux applications dont la fonction principale est l’alarme ou le calendrier. Après redémarrage, reprogrammer les échéances futures encore actives. Vérifier sur appareil les limitations Android pour deux réveils rapprochés en veille et la révocation de l’accès exact.

## Vérification d’intégration

- Cocher « Enfourner 45 min », puis « Repos 10 min ». Les deux barres évoluent indépendamment et chaque notification identifie sa recette et son étape.
- Décocher le repos, recocher, puis laisser passer l’ancienne échéance. Seule la nouvelle demande reste valable. Remettre ensuite à zéro et vérifier l’absence de demande planifiée et d’alerte résiduelle.
- Répéter en arrière-plan et écran verrouillé, puis hors ligne avec les notifications refusées. Tuer puis relancer l’app et vérifier le temps restant ou « Terminé ».
- Avec VoiceOver et TalkBack, vérifier la case, la valeur de la progression et l’état terminé. Tester aussi les recettes historiques, les durées ambiguës et une étape sans durée.

[Ticket #229](https://github.com/hadrienl/Parcourses/issues/229) · [Notifications locales Apple](https://developer.apple.com/documentation/usernotifications/scheduling-a-notification-locally-from-your-app) · [Alarmes Android](https://developer.android.com/develop/background-work/services/alarms)
