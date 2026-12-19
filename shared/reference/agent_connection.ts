// Connexion d'un agent IA depuis l'app (#158, lot 1) : lien pré-rempli de Claude et commande Codex, construits à
// l'identique sur iOS (`AgentConnection`) et Android (`AgentConnection`). Vecteurs : test-vectors/agent-connection/.

/** Encodage strict RFC 3986 : seuls `A–Z a–z 0–9 - . _ ~` restent en clair, octets UTF-8 en `%XX` majuscules. */
export function percentEncode(value: string): string {
  return [...new TextEncoder().encode(value)]
    .map((byte) => {
      const c = String.fromCharCode(byte);
      return /[A-Za-z0-9\-._~]/.test(c)
        ? c
        : "%" + byte.toString(16).toUpperCase().padStart(2, "0");
    })
    .join("");
}

/** Fenêtre d'ajout d'un connecteur personnalisé de claude.ai, pré-remplie (lien documenté par Anthropic). */
export function claudeURL(input: { endpoint: string }): string {
  return "https://claude.ai/customize/connectors?modal=add-custom-connector&connectorName=Parcourses" +
    "&connectorUrl=" + percentEncode(input.endpoint);
}

/**
 * Commande Codex (CLI, app et extension partagent `~/.codex/config.toml`). `codex mcp add` détecte OAuth et lance la
 * connexion aussitôt (vérifié avec codex-cli 0.177.4) : pas de `codex mcp login` à enchaîner.
 */
export function codexCommand(input: { endpoint: string }): string {
  return "codex mcp add parcourses --url " + shellWord(input.endpoint);
}

/**
 * Adresse collée telle quelle si elle ne contient que des caractères sans effet dans un shell (bash, zsh, PowerShell),
 * sinon entre apostrophes : `?`, `&` ou une espace casseraient la commande (`?` est un joker de zsh).
 */
export function shellWord(value: string): string {
  return /^[A-Za-z0-9\-._~:\/%+=@,]+$/.test(value)
    ? value
    : "'" + value.replaceAll("'", "'\\''") + "'";
}

export function codexTokenCommand(input: { endpoint: string; token: string }): string {
  return "export PARCOURSES_TOKEN=" + shellWord(input.token) + "\n" +
    codexCommand(input) + " --bearer-token-env-var PARCOURSES_TOKEN";
}

export function codexTokenConfig(input: { endpoint: string; token: string }): string {
  return "[mcp_servers.parcourses]\nurl = " + JSON.stringify(input.endpoint) +
    "\nhttp_headers = { Authorization = " + JSON.stringify("Bearer " + input.token) + " }";
}

/** Code court d'une connexion à approuver (#158, lot 2) : 8 caractères Crockford, sans espace ni tiret ; sinon null. */
export function pairingCode(input: { text: string }): string | null {
  const code = input.text.replace(/[\s-]/g, "").replace(/[a-z]/g, (c) => c.toUpperCase());
  return /^[0-9A-HJKMNP-TV-Z]{8}$/.test(code) ? code : null;
}

/** Lien du QR ou du bouton « Ouvrir dans Parcourses » ; le secret reste dans le fragment. */
export function pairingLink(input: { url: string }): { claimSecret: string; code: string } | null {
  const match =
    /^(?:https:\/\/parcourses\.hadrien\.eu\/p\/|parcourses:\/\/oauth-pairing)#([A-Za-z0-9_-]{43})\.([0-9A-HJKMNP-TV-Z]{8})$/
      .exec(input.url);
  return match ? { claimSecret: match[1], code: match[2] } : null;
}
