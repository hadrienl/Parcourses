# Vecteurs de la connexion d'un agent IA (#158, lots 1 et 3)

« Connexion agents → Connecter un agent » construit, à partir de l'adresse du serveur MCP (`menusEndpoint`), le lien
pré-rempli de Claude. Même nom sur les deux plateformes : `AgentConnection.claudeURL`. Référence TypeScript :
`shared/reference/agent_connection.ts`. Les vecteurs `002` à `004` (commandes Codex) ont été retirés avec #313.

Même format que `shared/test-vectors/recipe-progress/` : chaque fichier `NNN-*.json` décrit une fonction (`function`)
et ses cas (`input` → `expected`) ; les tests des apps lisent **tous** les fichiers et échouent sur une fonction
inconnue. Relus par `reference/agent_connection.test.ts` (`deno task test`).

| Fichier | Fonction | Entrée → sortie |
| --- | --- | --- |
| `001` | `claudeURL(endpoint)` | `https://claude.ai/customize/connectors?modal=add-custom-connector&connectorName=Parcourses&connectorUrl=<endpoint>` |

Règles :

- `connectorUrl` est encodé en RFC 3986 strict : seuls `A–Z a–z 0–9 - . _ ~` restent en clair, octets UTF-8 en `%XX`
  majuscules (`/` et `:` compris).

## Approbation depuis l'app (lot 2)

| Fichier | Fonction | Entrée → sortie |
| --- | --- | --- |
| `005` | `pairingCode(text)` | 8 caractères Crockford (sans `I L O U`), sans espace ni tiret, en majuscules ; sinon `null` |
| `006` | `pairingLink(url)` | `{claimSecret, code}` pour `https://parcourses.hadrien.eu/p/#…` ou `parcourses://oauth-pairing#…` ; sinon `null` |

## Retour de Claude sans connexion (#407)

| Fichier | Fonction | Entrée → sortie |
| --- | --- | --- |
| `007` | `includesClaude(names)` | vrai si le nom d'un agent connecté contient « claude », sans tenir compte de la casse |
