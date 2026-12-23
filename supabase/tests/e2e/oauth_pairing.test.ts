// Jumelage OAuth de bout en bout (#158, lot 2) : vrai client DCR/PKCE, vraies demandes d'Auth, fonction lancée dans
// le test (handler.ts) contre la pile locale.
import { assert, assertEquals } from "jsr:@std/assert@1";
import { handlePairing } from "../../functions/oauth-pairing/handler.ts";
import { localStack } from "./stack.ts";

const b64url = (b: Uint8Array) =>
  btoa(String.fromCharCode(...b)).replace(/\+/g, "-").replace(/\//g, "_")
    .replace(/=/g, "");
const random = () => b64url(crypto.getRandomValues(new Uint8Array(32)));

Deno.test("Jumelage : accord, refus, agent déjà autorisé, secrets", async () => {
  const stack = await localStack();
  const { url, anonKey } = stack, serviceKey = stack.serviceRoleKey;
  const config = {
    url,
    anonKey,
    serviceKey,
    secret: "secret-de-test",
    origins: ["https://parcourses.hadrien.eu"],
  };
  const api = async (
    path: string,
    body?: unknown,
    auth = anonKey,
    key = anonKey,
  ) => {
    const r = await fetch(url + path, {
      method: body ? "POST" : "GET",
      redirect: "manual",
      headers: {
        apikey: key,
        Authorization: "Bearer " + auth,
        "Content-Type": "application/json",
      },
      ...(body ? { body: JSON.stringify(body) } : {}),
    });
    const text = await r.text();
    return {
      status: r.status,
      data: text ? JSON.parse(text.startsWith("{") ? text : "null") : null,
      location: r.headers.get("location"),
    };
  };
  const pairing = async (body: unknown, token?: string, ip = random()) => {
    const r = await handlePairing(
      new Request("https://x/oauth-pairing", {
        method: "POST",
        headers: {
          "cf-connecting-ip": ip,
          ...(token ? { Authorization: "Bearer " + token } : {}),
        },
        body: JSON.stringify(body),
      }),
      config,
    );
    return { status: r.status, data: await r.json() };
  };
  const email = `pair-${crypto.randomUUID()}@example.invalid`,
    password = random();
  await api(
    "/auth/v1/admin/users",
    { email, password, email_confirm: true },
    serviceKey,
    serviceKey,
  );
  const jwt = (await api("/auth/v1/token?grant_type=password", {
    email,
    password,
  })).data.access_token;
  const rpc = async (p_action: string, p_args: Record<string, unknown>) =>
    (await api("/rest/v1/rpc/menus_execute", {
      p_action,
      p_args: { ...p_args, request_id: crypto.randomUUID() },
    }, jwt)).data;
  const calendar = (await rpc("calendar_create", { name: "Jumelage" }))
    .calendar_id;
  const callback = "http://127.0.0.1:7777/cb";
  const client = (await api("/auth/v1/oauth/clients/register", {
    client_name: "Agent de test",
    redirect_uris: [callback],
    token_endpoint_auth_method: "none",
  })).data.client_id;
  const verifiers = new Map<string, string>();
  const authorize = async () => {
    const verifier = random();
    const challenge = b64url(
      new Uint8Array(
        await crypto.subtle.digest(
          "SHA-256",
          new TextEncoder().encode(verifier),
        ),
      ),
    );
    const r = await api(
      "/auth/v1/oauth/authorize?" + new URLSearchParams({
        client_id: client,
        redirect_uri: callback,
        response_type: "code",
        code_challenge: challenge,
        code_challenge_method: "S256",
        state: "etat",
        scope: "email",
      }),
    );
    const id = new URL(r.location!).searchParams.get("authorization_id")!;
    verifiers.set(id, verifier);
    return id;
  };
  // L'agent échange le code reçu à son adresse de retour : Auth ouvre alors sa session.
  const exchange = async (redirect: string, authorization_id: string) => {
    const r = await fetch(url + "/auth/v1/oauth/token", {
      method: "POST",
      headers: { apikey: anonKey },
      body: new URLSearchParams({
        grant_type: "authorization_code",
        code: new URL(redirect).searchParams.get("code")!,
        redirect_uri: callback,
        client_id: client,
        code_verifier: verifiers.get(authorization_id)!,
      }),
    });
    const text = await r.text();
    assertEquals(r.status, 200, text);
  };
  const begin = async () => {
    const browser = { id: crypto.randomUUID(), poll_secret: random() };
    const authorization_id = await authorize();
    const started = await pairing({
      action: "start",
      ...browser,
      authorization_id,
    });
    assertEquals(started.status, 200, JSON.stringify(started.data));
    const replay = await pairing({
      action: "start",
      ...browser,
      authorization_id,
    });
    assertEquals(replay.data.claim_secret, started.data.claim_secret);
    assertEquals(replay.data.code, started.data.code);
    return { browser, authorization_id, ...started.data };
  };

  // Accord par le code court, en lecture seule.
  const first = await begin();
  assertEquals(
    (await pairing({ action: "claim", code: first.code })).status,
    403,
  );
  const claim = await pairing({ action: "claim", code: first.code }, jwt);
  assertEquals(claim.status, 200, JSON.stringify(claim.data));
  assertEquals(claim.data.client_name, "Agent de test");
  assertEquals(claim.data.redirect_host, "127.0.0.1:7777");
  assertEquals(claim.data.already_consented, false);
  const decide = {
    action: "decide",
    attempt_id: claim.data.attempt_id,
    decision: "approve",
    calendars: [{ id: calendar, writable: false }],
  };
  const decided = await pairing(decide, jwt);
  // L'app reçoit l'identifiant de l'agent accepté, pour lui ouvrir ensuite les favoris (#235).
  assertEquals(decided.data, { state: "approved", client_id: client });
  assertEquals((await pairing(decide, jwt)).data, { state: "approved" });
  // Remise du retour, lue par l'app (#335) : l'état seul, pour le compte qui a décidé.
  const status = { action: "status", attempt_id: claim.data.attempt_id };
  assertEquals(await pairing(status, jwt), {
    status: 200,
    data: { state: "approved" },
  });
  assertEquals((await pairing(status)).status, 403);
  const stranger = `pair-${crypto.randomUUID()}@example.invalid`;
  await api(
    "/auth/v1/admin/users",
    { email: stranger, password, email_confirm: true },
    serviceKey,
    serviceKey,
  );
  const strangerJwt = (await api("/auth/v1/token?grant_type=password", {
    email: stranger,
    password,
  })).data.access_token;
  const missing = { status: 404, data: { error: "not_found" } };
  assertEquals(await pairing(status, strangerJwt), missing);
  assertEquals(
    await pairing({ ...status, attempt_id: crypto.randomUUID() }, jwt),
    missing,
  );
  assertEquals(
    (await pairing({ ...status, attempt_id: "x" }, jwt)).status,
    400,
  );
  const polled = await pairing({ action: "poll", ...first.browser });
  assert(polled.data.redirect_url.startsWith(callback + "?code="));
  assertEquals(
    (await pairing({
      action: "poll",
      id: first.browser.id,
      poll_secret: random(),
    })).data,
    { state: "expired" },
  );
  await pairing({ action: "ack", ...first.browser });
  assertEquals((await pairing({ action: "poll", ...first.browser })).data, {
    state: "delivered",
  });
  // Accusé reçu, code pas encore échangé : l'app ne dit pas « connecté ».
  assertEquals((await pairing(status, jwt)).data, { state: "approved" });
  await exchange(polled.data.redirect_url, first.authorization_id);
  assertEquals((await pairing(status, jwt)).data, { state: "delivered" });
  const grants = (await rpc("agent_grants", {})).grants;
  assertEquals(grants.length, 1);
  assertEquals(grants[0].writable, false);
  // Lecture des favoris sans choix (#320) : vraie d'office, l'ancien réglage reste accepté sans effet.
  assertEquals(grants[0].read_favorites, true);
  await rpc("agent_favorites_set", {
    client_id: decided.data.client_id,
    read_favorites: true,
  });
  assertEquals((await rpc("agent_grants", {})).grants[0].read_favorites, true);

  // Agent déjà autorisé : la prise en charge ne livre rien, il faut un accord explicite.
  const again = await begin();
  const known = await pairing(
    { action: "claim", claim_secret: again.claim_secret },
    jwt,
  );
  assertEquals(known.data.already_consented, true);
  assertEquals(known.data.grants, [{
    calendar_id: calendar,
    writable: false,
  }]);
  assertEquals((await pairing({ action: "poll", ...again.browser })).data, {
    state: "claimed",
  });
  await pairing({ ...decide, attempt_id: known.data.attempt_id }, jwt);
  const returned =
    (await pairing({ action: "poll", ...again.browser })).data.redirect_url;
  assert(returned.startsWith(callback + "?code="));
  // Autre connexion du même agent pendant ce temps : sa session ne vaut pas pour celle-ci.
  const parallel = await begin();
  const other = await pairing({ action: "claim", code: parallel.code }, jwt);
  await pairing({ ...decide, attempt_id: other.data.attempt_id }, jwt);
  const states = async () =>
    await Promise.all(
      [known, other].map(async ({ data }) =>
        (await pairing({ action: "status", attempt_id: data.attempt_id }, jwt))
          .data.state
      ),
    );
  assertEquals(await states(), ["approved", "approved"]);
  // Sans accusé de réception : la session suffit.
  await exchange(returned, again.authorization_id);
  assertEquals(await states(), ["delivered", "approved"]);

  // Refus d'un nouveau client : retour d'erreur, aucun droit.
  await rpc("agent_revoke", { client_id: client });
  const third = await begin();
  const refused = await pairing(
    { action: "claim", claim_secret: third.claim_secret },
    jwt,
  );
  const denied = await pairing({
    action: "decide",
    attempt_id: refused.data.attempt_id,
    decision: "deny",
  }, jwt);
  assertEquals(denied.data.state, "denied", JSON.stringify(denied.data));
  assert(
    (await pairing({ action: "poll", ...third.browser })).data.redirect_url
      .includes("error=access_denied"),
  );
  assertEquals((await rpc("agent_grants", {})).grants.length, 0);

  // Libération et annulation par la page.
  const fourth = await begin();
  const held = await pairing({ action: "claim", code: fourth.code }, jwt);
  await pairing({ action: "release", attempt_id: held.data.attempt_id }, jwt);
  assertEquals((await pairing({ action: "cancel", ...fourth.browser })).data, {
    state: "cancelled",
  });
  // Par l'autre compte : le premier a déjà fait ses cinq prises en charge de la minute.
  assertEquals(
    (await pairing({ action: "claim", code: fourth.code }, strangerJwt)).status,
    404,
  );
});
