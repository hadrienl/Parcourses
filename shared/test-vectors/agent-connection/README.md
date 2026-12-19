# Vecteurs de la connexion d'un agent IA (#158, lots 1 et 3)

« Agents autorisés → Connecter un agent » construit, à partir de l'adresse du serveur MCP (`menusEndpoint`), le lien
pré-rempli de Claude, la commande Codex OAuth et les configurations Codex par jeton. Mêmes noms sur les deux plateformes : `AgentConnection.claudeURL`,
`AgentConnection.codexCommand`, `AgentConnection.codexTokenCommand`, `AgentConnection.codexTokenConfig`. Référence TypeScript : `shared/reference/agent_connection.ts`.

Même format que `shared/test-vectors/recipe-progress/` : chaque fichier `NNN-*.json` décrit une fonction (`function`)
et ses cas (`input` → `expected`) ; les tests des apps lisent **tous** les fichiers et échouent sur une fonction
inconnue. Relus par `reference/agent_connection.test.ts` (`deno task test`).

| Fichier | Fonction | Entrée → sortie |
| --- | --- | --- |
| `001` | `claudeURL(endpoint)` | `https://claude.ai/customize/connectors?modal=add-custom-connector&connectorName=Parcourses&connectorUrl=<endpoint>` |
| `002` | `codexCommand(endpoint)` | `codex mcp add parcourses --url <endpoint>` |

Règles :

- `connectorUrl` est encodé en RFC 3986 strict : seuls `A–Z a–z 0–9 - . _ ~` restent en clair, octets UTF-8 en `%XX`
  majuscules (`/` et `:` compris).
- L'adresse de la commande Codex est collée telle quelle si elle ne contient que `A–Z a–z 0–9 - . _ ~ : / % + = @ ,`,
  sinon placée entre apostrophes (`'` devient `'\''`) : `?`, `&` ou une espace casseraient la commande.
- Pas de `codex mcp login` : `codex mcp add` détecte OAuth et lance la connexion aussitôt (codex-cli 0.177.4, vérifié
  contre un serveur OAuth local le 2026-12-18). `codex mcp login parcourses` reste le recours si elle échoue.

## Approbation depuis l'app (lot 2)

| Fichier | Fonction | Entrée → sortie |
| --- | --- | --- |
| `005` | `pairingCode(text)` | 8 caractères Crockford (sans `I L O U`), sans espace ni tiret, en majuscules ; sinon `null` |
| `006` | `pairingLink(url)` | `{claimSecret, code}` pour `https://parcourses.hadrien.eu/p/#…` ou `parcourses://oauth-pairing#…` ; sinon `null` |
