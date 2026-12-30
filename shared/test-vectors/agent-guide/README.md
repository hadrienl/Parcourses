# Pas à pas et vidéo de chaque agent (#385)

`guides.json` porte les textes communs à iOS et Android (`AgentGuide`), par `AgentClient`. Les tests des apps comparent
leurs textes à ce fichier. `intro` : premier paragraphe de la page.
`account` : compte à utiliser, toujours visible avant le bouton ; `unconnected` : aide au retour du navigateur sans
connexion (#407). `null` : aucun bloc.
`video` à `null` : aucune ligne vidéo. `steps` vide : aucun pas à pas. `request` : demande à
copier. Durée affichée : « {seconds} secondes, sans paroles ».
