# #158 — POC MCP local (archive)

**Architecture écartée.** L’utilisateur a retenu un endpoint MCP Supabase avec données partagées et synchronisation mobile. Ce prototype est conservé comme résultat d’étude uniquement ; voir `docs/weekly-menus.md`.

Ce dossier est un prototype isolé, autorisé dans la session de conception. Il ne contient aucun changement des apps Parcourses, aucune migration, aucun déploiement. Données fictives en mémoire uniquement.

## Résultat actuel

Le banc valide la mécanique d’un **pont local stdio → endpoint MCP HTTP**, l’échange de code OAuth avec PKCE et quelques invariants du CRUD. Il ne valide pas encore la chaîne **Claude Desktop réel → smartphone**.

| Vérification réalisée | Résultat |
| --- | --- |
| Métadonnées OAuth de la ressource et refus sans jeton | Réussi |
| Aucun code avant accord de l’hôte fictif ; callback enregistré et state | Réussi |
| PKCE invalide refusé ; code valide utilisable une seule fois | Réussi |
| MCP via le SDK officiel, quatre outils fictifs | Réussi |
| Création idempotente, mise à jour, conflit de révision, suppression | Réussi |
| Client SDK en stdio → processus pont → endpoint HTTP | Réussi |
| Révocation du jeton | Réussi |
| Certificat auto-signé refusé ; certificat explicitement approuvé accepté sans désactiver TLS | Réussi, Node sur boucle locale uniquement |
| Publication mDNS Node → navigateur natif `dns-sd` | Non concluante : `EHOSTUNREACH 224.0.0.251:5353`, y compris lors de l’essai hors bac à sable |
| Claude Desktop réel, découverte et OAuth intégrés au pont | Non testé |
| Serveur sur téléphone, réseau entre appareils, arrière-plan et verrouillage | Non testé |

## Conclusion documentaire pour Claude Desktop

Les connecteurs distants configurés dans Claude passent par le cloud Anthropic ; ils ne peuvent pas accéder à une adresse LAN du téléphone. Un serveur MCP local / une extension Desktop s’exécute en revanche sur le Mac. La piste à étudier est donc une extension locale qui découvre et contacte le serveur du téléphone. **Cette intégration cliente est une proposition à valider**, pas un remplacement du serveur mobile par le Mac.

Sources officielles consultées le 6 décembre 2026 :
- [Réseau des connecteurs distants](https://support.claude.com/en/articles/11175166-get-started-with-custom-connectors-using-remote-mcp)
- [Extensions Desktop locales](https://support.claude.com/en/articles/10949351-getting-started-with-local-mcp-servers-on-claude-desktop)
- [SDK MCP TypeScript](https://github.com/modelcontextprotocol/typescript-sdk)

Claude Desktop est installé sur ce Mac (version constatée : `18.35363.2`). Sa configuration n’a pas été modifiée ; aucune conversation n’y a été envoyée. La documentation ne suffit pas à certifier le comportement exact de cette version.

## Relancer

Prérequis : Node.js, npm ; OpenSSL pour TLS ; macOS avec `dns-sd` pour la sonde de découverte.

```sh
cd prototypes/158-mcp-local
npm ci --ignore-scripts --cache /tmp/parcourses-158-npm-cache
npm test
node tls-probe.mjs
node discovery-smoke.mjs
```

La sonde mDNS dure au plus huit secondes et publie un nom aléatoire `Parcourses-POC-…`, le port 43158 et des métadonnées fictives, sans jeton. L’annonce seule ne signifie pas qu’un serveur écoute ni qu’il est authentifié. En cas d’échec multicast, le test n’établit rien sur la faisabilité Bonjour sur smartphone. Ne pas réessayer en boucle.

## Fichiers

- `host.mjs` : hôte fictif limité à `127.0.0.1`, OAuth via routeurs officiels, autorisations en mémoire et CRUD minimal. L’approbation du terminal remplace seulement l’accord sur le smartphone pour ce banc.
- `bridge.mjs` : adaptateur stdio vers cet hôte fictif. Il utilise un jeton temporaire transmis par le test ; il n’implémente pas encore le parcours OAuth interactif ni la découverte.
- `smoke.mjs` : exécute les 13 vérifications intégrées et ferme hôte et processus pont.
- `tls-probe.mjs` : deux vérifications TLS sur le même hôte, avec certificat éphémère supprimé après test ; aucun certificat ajouté au trousseau.
- `discovery-smoke.mjs` : sonde de découverte indépendante.
- `claude-config.example.json` : fragment préparatoire, non installé, à fusionner avec une configuration existante seulement lors d’un essai explicite.

## Limites importantes du banc

- HTTP est limité à la boucle locale : le pont refuse une adresse LAN HTTP. Aucun contournement de TLS (`rejectUnauthorized: false`, etc.).
- Le SDK installé est épinglé à `1.32.2` ; les essais prouvent uniquement la version de protocole négociée par ce SDK, pas une conformité à toutes les révisions MCP.
- Pas d’identité durable d’agent, de refresh token, de consentement mémorisé ou de persistance des données/jetons. Tout disparaît à l’arrêt.
- Le flux d’autorisation répond par un état pending spécifique au banc. L’accord injecté côté hôte déclenche un appel au callback loopback. Ce n’est **pas** encore la navigation OAuth d’un navigateur réel avec une confirmation sur un autre appareil.
- Les outils portent seulement titre, date et parts fictifs. Ils ne constituent pas le contrat définitif des recettes, du calendrier partagé ni des achats.
- Les tests réseau concernent le même Mac ; aucun résultat ne vaut essai entre deux appareils.
- Aucune donnée, session, clé ou configuration de production n’est utilisée.

## Étape suivante pour choisir le chemin

1. Valider avec l’utilisateur le principe d’une extension locale Claude Desktop nécessaire à la découverte LAN.
2. Compléter le pont avec découverte, sélection du téléphone, confiance TLS vérifiable et fournisseur OAuth client interactif.
3. Faire un essai dans Claude Desktop réel, avec une configuration de POC explicite et réversible.
4. Porter l’hôte fictif dans une mini-app mobile distincte de Parcourses, puis tester sur appareils réels. Un Android connecté a été recensé ; l’inventaire iOS via `simctl` n’était pas accessible dans le contexte restreint. Aucun appareil n’a été modifié.
5. Relever les résultats premier plan, arrière-plan, verrouillage, suspension, arrêt, révocation, refus réseau et changement de Wi-Fi.

La première étape de faisabilité est commencée et reproductible ; la faisabilité du parcours complet reste ouverte.
