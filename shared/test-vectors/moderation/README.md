# Vecteurs du signalement et du blocage (#173, lots 1 et 3)

Les deux apps lisent les erreurs du serveur et affichent les textes du signalement et du blocage de la même façon.
Fonctions pures, même nom sur les deux plateformes : `ModerationDecisions.reportErrorKind` et `ModerationTexts`
(Swift : `ios/Parcourses/Data/Moderation/` ; Kotlin : `android/core/data/.../moderation/`). Même format que
`shared/test-vectors/sharing/` : chaque fichier `NNN-*.json` décrit une fonction (`function`) et ses cas (`input` →
`expected`) ; les tests des deux apps lisent **tous** les fichiers et échouent sur une fonction inconnue.

Conception : #173 §4 (contrat serveur), §7 (textes) ; maquette `design/173-signaler-bloquer.html` (#175).

| Fichier | Fonction | Entrée → sortie |
| --- | --- | --- |
| `001` | `reportErrorKind(error)` | `reportLimit` \| `notFound` \| `offline` \| `unknown` |
| `002` | `moderationText(key, args)` | texte exact affiché |

`error` est le champ `error` de l'Edge Function `report-content`, ou le message de la RPC `block_user` ; `null` quand
le serveur n'a pas répondu (hors ligne, délai). Seuls les noms du contrat §4 sont traduits (`report_limit`,
`not_found`, `invalid_kind`, `invalid_block`, `rpc_failed`) : tout autre nom donne `unknown`.

Textes (`002`) : espaces insécables (U+00A0) dans les guillemets, avant « ? », « : » et « h ». Chaque app garde son
apostrophe (`'` sur iOS, `’` sur Android) : les tests remplacent `’` par `'` des deux côtés avant de comparer.

## Noms communs (à reporter dans `SYNC.md`)

- **Modèles** : `ContentReportKind` (`list`, `calendar`, `invitation`, `member`, `product` ; `calendar` déclaré dès la
  v0.1.x, utilisé par les Menus depuis le lot 3) ; `ContentReportResult` (`reportId`, `notified`) ;
  `ContentReportErrorKind` (`reportLimit`, `notFound`, `offline`, `unknown`) ; `ReceivedInvitation.inviterId`
  (colonne `inviter_id` de `my_invitations`, facultative ; le serveur ne la renvoie pas).
- **Menus** (lot 3) : `MenuInvitation.ownerId` et `ownerName` (`owner_id`, `owner_name` de l'instantané),
  `MenuCalendar.ownerId` ; le prénom du propriétaire d'un calendrier partagé vient de l'action `sharing`
  (`owner_name`).
- **Passerelle** : `reportContent(kind, targetId, block)` → `ContentReportResult` (Edge Function `report-content`) ;
  `blockUser(userId)` (RPC `block_user`) ; `invitationSender(invitationId)` (RPC `invitation_sender`) : « Bloquer
  {prénom} » sur une invitation reçue demande d'abord l'expéditeur, puis le bloque.
- **Appareil** : `reportedProductIds`, ensemble persistant des produits du catalogue signalés depuis cet appareil,
  retirés des suggestions. Pas de file hors ligne : l'action échoue avec un message.
