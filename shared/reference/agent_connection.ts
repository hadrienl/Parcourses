// Connexion d'un agent IA depuis l'app (#158, lot 1) : lien pré-rempli de Claude et connexions à approuver, à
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

/** Claude figure parmi les agents connectés, par connexion ou par jeton (#407). */
export function includesClaude(input: { names: string[] }): boolean {
  return input.names.some((name) => name.toLowerCase().includes("claude"));
}
