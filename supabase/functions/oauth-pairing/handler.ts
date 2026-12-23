// Jumelage d'une demande OAuth avec l'app (#158, lot 2). La page /oauth/ (sans session) ouvre et suit le jumelage ;
// l'app, avec la session de l'utilisateur, le prend en charge et décide. Rien de secret n'est journalisé.

export type Config = {
  url: string;
  anonKey: string;
  serviceKey: string;
  secret: string;
  origins: string[];
};

const enc = new TextEncoder();
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const SECRET = /^[A-Za-z0-9_-]{43}$/;
const AUTHORIZATION = /^[A-Za-z0-9_-]{8,128}$/;
// Base32 de Crockford : ni I, ni L, ni O, ni U.
const ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
const CODE = /^[0-9A-HJKMNP-TV-Z]{8}$/;

const b64url = (bytes: Uint8Array) =>
  btoa(String.fromCodePoint(...bytes)).replaceAll("+", "-").replaceAll("/", "_")
    .replaceAll("=", "");
const unb64url = (text: string) =>
  Uint8Array.from(
    atob(text.replaceAll("-", "+").replaceAll("_", "/")),
    (c) => c.codePointAt(0)!,
  );
const hex = (bytes: Uint8Array) =>
  Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("");
const sha256 = async (text: string) =>
  new Uint8Array(await crypto.subtle.digest("SHA-256", enc.encode(text)));
async function hmac(secret: string, text: string) {
  const key = await crypto.subtle.importKey(
    "raw",
    enc.encode(secret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"],
  );
  return new Uint8Array(
    await crypto.subtle.sign("HMAC", key, enc.encode(text)),
  );
}
export function shortCode(bytes: Uint8Array) {
  // 40 bits : 8 caractères de 5 bits.
  let n = 0n;
  for (const b of bytes.slice(0, 5)) n = (n << 8n) | BigInt(b);
  let code = "";
  for (let i = 7; i >= 0; i--) {
    code += ALPHABET[Number((n >> BigInt(i * 5)) & 31n)];
  }
  return code;
}
const aesKey = async (secret: string) =>
  crypto.subtle.importKey(
    "raw",
    await sha256("aes|" + secret),
    "AES-GCM",
    false,
    ["encrypt", "decrypt"],
  );
async function seal(secret: string, id: string, text: string) {
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const data = await crypto.subtle.encrypt(
    { name: "AES-GCM", iv, additionalData: enc.encode(id) },
    await aesKey(secret),
    enc.encode(text),
  );
  return b64url(iv) + "." + b64url(new Uint8Array(data));
}
async function open(secret: string, id: string, sealed: string) {
  const [iv, data] = sealed.split(".");
  return new TextDecoder().decode(
    await crypto.subtle.decrypt(
      { name: "AES-GCM", iv: unb64url(iv), additionalData: enc.encode(id) },
      await aesKey(secret),
      unb64url(data),
    ),
  );
}
// Même destination que la demande : schéma, hôte, port et chemin ; HTTPS ou boucle locale seulement.
export function matchesRedirect(value: unknown, expected: string) {
  try {
    if (typeof value !== "string") return false;
    const url = new URL(value), want = new URL(expected);
    const loopback = url.protocol === "http:" &&
      ["127.0.0.1", "localhost", "[::1]"].includes(url.hostname);
    return (url.protocol === "https:" || loopback) &&
      url.protocol === want.protocol && url.host === want.host &&
      url.pathname === want.pathname && !url.username && !url.password;
  } catch {
    return false;
  }
}

const STATUS: Record<string, number> = {
  invalid_request: 400,
  account_required: 403,
  calendar_access_denied: 403,
  calendars_required: 400,
  not_found: 404,
  conflict: 409,
  in_progress: 409,
  rate_limited: 429,
  temporarily_unavailable: 503,
};
class Refusal extends Error {}

export async function handlePairing(
  request: Request,
  config: Config,
  http: typeof fetch = fetch,
): Promise<Response> {
  const origin = request.headers.get("Origin");
  const headers: Record<string, string> = {
    "Cache-Control": "no-store",
    Vary: "Origin",
  };
  if (origin && config.origins.includes(origin)) {
    headers["Access-Control-Allow-Origin"] = origin;
    headers["Access-Control-Allow-Headers"] = "apikey, content-type";
    headers["Access-Control-Allow-Methods"] = "POST";
  }
  const reply = (body: unknown, status = 200) =>
    Response.json(body, { status, headers });
  // Un site tiers ne pilote pas de jumelage depuis le navigateur de quelqu'un (l'app n'envoie pas d'Origin).
  if (origin && !config.origins.includes(origin)) {
    return reply({ error: "invalid_request" }, 403);
  }
  if (request.method === "OPTIONS") {
    return new Response(null, { status: 204, headers });
  }

  const rpc = async (name: string, body: Record<string, unknown>) => {
    const res = await http(config.url + "/rest/v1/rpc/" + name, {
      method: "POST",
      headers: {
        apikey: config.serviceKey,
        Authorization: "Bearer " + config.serviceKey,
        "Content-Type": "application/json",
      },
      body: JSON.stringify(body),
    });
    if (!res.ok) throw new Refusal("temporarily_unavailable");
    const data = await res.json();
    if (data.error) throw new Refusal(data.error);
    return data;
  };
  const service = (op: string, p: Record<string, unknown>) =>
    rpc("oauth_pairing_service", { op, p });
  // Appel à Auth avec la session de la personne : la demande OAuth ne devient la sienne qu'ici.
  const auth = async (path: string, token: string, body?: unknown) => {
    const res = await http(config.url + "/auth/v1/" + path, {
      method: body ? "POST" : "GET",
      headers: {
        apikey: config.anonKey,
        Authorization: token,
        "Content-Type": "application/json",
      },
      ...(body ? { body: JSON.stringify(body) } : {}),
    });
    const data = await res.json().catch(() => ({}));
    return { ok: res.ok, data };
  };
  // Session d'application vérifiée par Auth : ni jeton personnel, ni jeton d'agent OAuth (claim client_id).
  const account = async () => {
    const token = request.headers.get("Authorization") ?? "";
    const match = /^Bearer [^.\s]+\.([^.\s]+)\.[^.\s]+$/.exec(token);
    if (!match) throw new Refusal("account_required");
    const { ok, data } = await auth("user", token);
    if (!ok || !data.id || data.is_anonymous) {
      throw new Refusal("account_required");
    }
    const claims = JSON.parse(new TextDecoder().decode(unb64url(match[1])));
    if (claims.client_id || !claims.session_id || claims.sub !== data.id) {
      throw new Refusal("account_required");
    }
    return {
      token,
      user: { user_id: data.id, session_id: claims.session_id },
    };
  };
  const ip = request.headers.get("cf-connecting-ip") ??
    request.headers.get("x-forwarded-for")?.split(",").at(-1)?.trim() ??
    "unknown";

  try {
    if (request.method !== "POST") throw new Refusal("invalid_request");
    if (!config.secret) throw new Refusal("temporarily_unavailable");
    const raw = await request.text();
    if (raw.length > 20000) throw new Refusal("invalid_request");
    let body: Record<string, unknown>;
    try {
      body = JSON.parse(raw);
    } catch {
      throw new Refusal("invalid_request");
    }
    const text = (name: string, shape: RegExp) => {
      const value = body?.[name];
      if (typeof value !== "string" || !shape.test(value)) {
        throw new Refusal("invalid_request");
      }
      return value;
    };

    switch (body?.action) {
      case "start": {
        const id = text("id", UUID), poll = text("poll_secret", SECRET);
        const authorization_id = text("authorization_id", AUTHORIZATION);
        // Secrets dérivés : un « start » rejoué (rechargement, réponse perdue) rend les mêmes valeurs.
        const claim = b64url(
          await hmac(config.secret, `claim|${id}|${poll}`),
        );
        const code = shortCode(
          await hmac(config.secret, `code|${id}|${poll}`),
        );
        const data = await service("start", {
          id,
          authorization_id,
          ip,
          poll_hash: hex(await sha256(poll)),
          claim_hash: hex(await sha256(claim)),
          code_hash: hex(await hmac(config.secret, "codehash|" + code)),
        });
        return reply({
          claim_secret: claim,
          code,
          loopback: data.loopback,
          expires_in: Math.max(
            0,
            Math.floor((Date.parse(data.expires_at) - Date.now()) / 1000),
          ),
        });
      }
      case "poll":
      case "cancel":
      case "ack": {
        const id = text("id", UUID), poll = text("poll_secret", SECRET);
        const data = await service(body.action, {
          id,
          poll_hash: hex(await sha256(poll)),
        });
        return reply({
          state: data.state,
          ...(body.action === "poll" && data.redirect_ciphertext
            ? {
              redirect_url: await open(
                config.secret,
                id,
                data.redirect_ciphertext,
              ),
            }
            : {}),
        });
      }
      case "claim": {
        const { user } = await account();
        const by = typeof body.claim_secret === "string"
          ? {
            claim_hash: hex(await sha256(text("claim_secret", SECRET))),
          }
          : {
            code_hash: hex(
              await hmac(config.secret, "codehash|" + text("code", CODE)),
            ),
          };
        const data = await service("claim", {
          ...user,
          ...by,
          ip,
          attempt_id: crypto.randomUUID(),
        });
        const redirect = new URL(data.redirect_uri);
        return reply({
          attempt_id: data.attempt_id,
          client_name: data.client_name,
          redirect_host: redirect.host,
          loopback: redirect.protocol === "http:",
          scope: data.scope,
          expires_in: Math.max(
            0,
            Math.floor((Date.parse(data.expires_at) - Date.now()) / 1000),
          ),
          already_consented: data.already_consented,
          grants: data.grants,
        });
      }
      case "release": {
        const { user } = await account();
        await service("release", {
          ...user,
          attempt_id: text("attempt_id", UUID),
        });
        return reply({ ok: true });
      }
      case "status": {
        // L'état seul (#335) : ni adresse de retour, ni identifiant.
        const { user } = await account();
        const data = await rpc("oauth_pairing_status", {
          p: { ...user, ip, attempt_id: text("attempt_id", UUID) },
        });
        return reply({ state: data.state });
      }
      case "decide": {
        const { token, user } = await account();
        const attempt_id = text("attempt_id", UUID);
        const decision = text("decision", /^(approve|deny)$/);
        const state = decision === "approve" ? "approved" : "denied";
        const begun = await service("begin", {
          ...user,
          attempt_id,
          decision,
          calendars: body.calendars,
        });
        if (begun.done) return reply({ state: begun.done });
        try {
          const path = "oauth/authorizations/" +
            encodeURIComponent(begun.authorization_id);
          const details = await auth(path, token);
          if (!details.ok) throw new Refusal("not_found");
          let redirect = details.data.redirect_url;
          if (redirect) {
            // Agent déjà autorisé : Auth a rendu le retour dès la lecture. Un refus le laisse sans suite.
            if (decision === "deny") redirect = undefined;
          } else {
            if (
              details.data.client?.id !== begun.client_id ||
              details.data.redirect_uri !== begun.redirect_uri
            ) throw new Refusal("conflict");
            const consent = await auth(path + "/consent", token, {
              action: decision,
            });
            if (!consent.ok) throw new Refusal("temporarily_unavailable");
            redirect = consent.data.redirect_url;
          }
          if (redirect && !matchesRedirect(redirect, begun.redirect_uri)) {
            throw new Refusal("conflict");
          }
          await service("finish", {
            ...user,
            attempt_id,
            // Lié au jumelage, pas seulement chiffré : voir « poll ».
            redirect_ciphertext: redirect
              ? await seal(config.secret, begun.id, redirect)
              : null,
          });
        } catch (error) {
          // Échec fermé : aucun droit écrit, la connexion est à recommencer.
          await service("fail", { ...user, attempt_id }).catch(() => {});
          throw error;
        }
        // L'app ouvre ensuite les favoris à cet agent précis (#235), sans le deviner par son nom.
        return reply({ state, client_id: begun.client_id });
      }
      default:
        throw new Refusal("invalid_request");
    }
  } catch (error) {
    const code = error instanceof Refusal
      ? error.message
      : "temporarily_unavailable";
    return reply({ error: code }, STATUS[code] ?? 400);
  }
}
