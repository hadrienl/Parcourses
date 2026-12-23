# Google Play : déclarations de l'alarme des minuteurs · #308

À remplir par l'utilisateur dans la Play Console, avant d'envoyer la première version qui contient #308. **Rien n'a été envoyé à Google.** Pages lues le 22 décembre 2026.

| Autorisation du manifeste | À déclarer ? | Où |
| --- | --- | --- |
| `USE_FULL_SCREEN_INTENT` | Oui | Contenu de l'application, « Intents plein écran » |
| `FOREGROUND_SERVICE_SYSTEM_EXEMPTED` | À prévoir : Google demande une description et une vidéo par type de service, sans citer ce type dans son tableau | Contenu de l'application, « Services de premier plan » |
| `SCHEDULE_EXACT_ALARM` | Aucune déclaration trouvée dans les pages lues ; la personne donne l'accès dans les réglages | |

## Plein écran

Depuis Android 14, Google n'accorde d'office cette autorisation qu'aux apps d'appel ou de réveil. Les autres peuvent la demander à la personne ([Google](https://support.google.com/googleplay/android-developer/answer/13392821)). Parcourses n'est pas un réveil.

- **L'app est-elle éligible à l'accord automatique ?** Répondre **non**.
- **Usage, texte proposé :** « Parcourses affiche les recettes et lance un minuteur par étape de cuisson. L'utilisateur peut choisir, dans Compte > Minuteurs de recette, que la fin d'un minuteur occupe l'écran verrouillé, avec "Arrêter" et "Ouvrir la recette". L'option est désactivée par défaut. Sans cette autorisation, l'alarme reste une notification. »

L'option est coupée par défaut, et l'app vérifie `canUseFullScreenIntent()` avant chaque alarme.

## Service de premier plan `systemExempted`

Android ouvre ce type aux apps qui ont l'accès aux alarmes exactes ([Android](https://developer.android.com/develop/background-work/services/fgs/service-types#system-exempted)). Sans cet accès, l'app ne démarre pas le service et envoie une simple notification.

- **Description proposée :** « À la fin d'un minuteur lancé par l'utilisateur, le service joue la sonnerie d'alarme jusqu'à ce qu'il l'arrête, cinq minutes au plus. »
- **Effet d'un report ou d'une interruption :** « L'utilisateur n'entend pas la fin de la cuisson. Le plat peut brûler. »
- **Vidéo à tourner :** cocher « Repos 1 min », verrouiller, laisser sonner, toucher « Arrêter ».

## Points incertains

- Google ne dit pas si un minuteur de cuisine compte comme une « alarme ». La réponse « non » évite de le prétendre.
- Google ne dit pas si `systemExempted` apparaît dans le formulaire. S'il manque, il n'y a rien à remplir ; si l'envoi est refusé pour ce motif, prévenir avant de changer de type.

La section « Sécurité des données » ne change pas : minuteurs, sonnerie choisie et widget restent sur l'appareil.
