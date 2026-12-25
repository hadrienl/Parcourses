// Reconnexion d'un agent déjà autorisé (#237), de bout en bout : vrai client DCR/PKCE, vraies demandes d'Auth, vrai
// serveur MCP (protocol.ts) contre la pile locale. Suit les appels de la page /oauth/ : lecture préalable, Auth au clic,
// puis écriture des droits.
import { assert, assertEquals } from "jsr:@std/assert@1";
import { handleMcp } from "../../functions/menus-mcp/protocol.ts";
import { localStack } from "./stack.ts";

const b64url = (b: Uint8Array) =>
  btoa(String.fromCharCode(...b)).replace(/\+/g, "-").replace(/\//g, "_")
    .replace(/=/g, "");
const random = () => b64url(crypto.getRandomValues(new Uint8Array(32)));

Deno.test("Reconnexion : ajout de B, retrait de A, abandon, accès existants gardés", async () => {
  const { url, anonKey, serviceRoleKey } = await localStack();
  const api = async (path: string, body?: unknown, token = anonKey) => {
    const r = await fetch(url + path, {
      method: body ? "POST" : "GET",
      redirect: "manual",
      headers: {
        apikey: token === serviceRoleKey ? serviceRoleKey : anonKey,
        Authorization: "Bearer " + token,
        "Content-Type": "application/json",
      },
      ...(body ? { body: JSON.stringify(body) } : {}),
    });
    const text = await r.text();
    return {
      status: r.status,
      data: /^[{\[n]/.test(text) ? JSON.parse(text) : null,
      location: r.headers.get("location"),
    };
  };
  const account = async () => {
    const email = `reconnect-${crypto.randomUUID()}@example.invalid`;
    const password = random();
    await api(
      "/auth/v1/admin/users",
      { email, password, email_confirm: true },
      serviceRoleKey,
    );
    return (await api("/auth/v1/token?grant_type=password", {
      email,
      password,
    })).data.access_token as string;
  };
  const jwt = await account(), stranger = await account();
  const rpc = async (p_action: string, p_args: Record<string, unknown> = {}) =>
    (await api("/rest/v1/rpc/menus_execute", {
      p_action,
      p_args: { ...p_args, request_id: crypto.randomUUID() },
    }, jwt)).data;
  const a = (await rpc("calendar_create", { name: "A" })).calendar_id;
  const b = (await rpc("calendar_create", { name: "B" })).calendar_id;

  const callback = "https://agent.example.invalid/cb";
  const client = (await api("/auth/v1/oauth/clients/register", {
    client_name: "Agent de test",
    redirect_uris: [callback],
    token_endpoint_auth_method: "none",
  })).data.client_id;
  const authorize = async (scope = "email") => {
    const verifier = random();
    const hash = await crypto.subtle.digest(
      "SHA-256",
      new TextEncoder().encode(verifier),
    );
    const r = await api(
      "/auth/v1/oauth/authorize?" + new URLSearchParams({
        client_id: client,
        redirect_uri: callback,
        response_type: "code",
        code_challenge: b64url(new Uint8Array(hash)),
        code_challenge_method: "S256",
        state: "etat",
        scope,
      }),
    );
    const id = new URL(r.location!).searchParams.get("authorization_id")!;
    return { id, verifier, path: "/auth/v1/oauth/authorizations/" + id };
  };
  const token = async (form: Record<string, string>) => {
    const r = await fetch(url + "/auth/v1/oauth/token", {
      method: "POST",
      headers: { apikey: anonKey },
      body: new URLSearchParams({ client_id: client, ...form }),
    });
    const data = await r.json();
    assertEquals(r.status, 200, JSON.stringify(data));
    return data as { access_token: string; refresh_token: string };
  };
  const exchange = (back: string, verifier: string) =>
    token({
      grant_type: "authorization_code",
      code: new URL(back).searchParams.get("code")!,
      redirect_uri: callback,
      code_verifier: verifier,
    });
  const review = (id: string, as = jwt) =>
    api("/rest/v1/rpc/oauth_request_review", { p_authorization_id: id }, as);
  const grant = (calendars: { id: string; writable: boolean }[]) =>
    rpc("agent_grant", { client_id: client, calendars });
  // L'agent, par le serveur MCP.
  const tool = async (
    agent: string,
    name: string,
    args: Record<string, unknown> = {},
  ) => {
    const r = await handleMcp(
      new Request("https://x/menus-mcp", {
        method: "POST",
        headers: { Authorization: "Bearer " + agent },
        body: JSON.stringify({
          jsonrpc: "2.0",
          id: 1,
          method: "tools/call",
          params: { name, arguments: args },
        }),
      }),
      { url, key: anonKey },
    );
    return (await r.json()).result;
  };
  const visible = async (agent: string) =>
    (await tool(agent, "calendars_list")).structuredContent.calendars
      .map((c: { id: string }) => c.id).sort();

  // Première connexion : la lecture préalable ne dit rien, la page suit le parcours d'accord.
  const first = await authorize();
  assertEquals(await review(first.id), {
    status: 200,
    data: null,
    location: null,
  });
  assertEquals((await api(first.path, undefined, jwt)).data.client.id, client);
  await grant([{ id: a, writable: true }]);
  const accepted =
    (await api(first.path + "/consent", { action: "approve" }, jwt)).data;
  let agent = await exchange(accepted.redirect_url, first.verifier);
  assertEquals(await visible(agent.access_token), [a]);

  // Page abandonnée : la lecture préalable ne lie ni n'approuve la demande, et rien ne change.
  const abandoned = await authorize();
  for (let i = 0; i < 2; i++) {
    assertEquals((await review(abandoned.id)).data, {
      client_id: client,
      client_name: "Agent de test",
      redirect_uri: callback,
      scope: "email",
      grants: [{ calendar_id: a, writable: true }],
    });
  }
  assertEquals((await review(abandoned.id, stranger)).data, null);
  assertEquals((await review(abandoned.id, anonKey)).status, 401);
  assert((await review(abandoned.id, agent.access_token)).status >= 400);
  assertEquals(await visible(agent.access_token), [a]);
  // Renouvellement automatique : aucune demande, aucun nouvel accord.
  agent = await token({
    grant_type: "refresh_token",
    refresh_token: agent.refresh_token,
  });
  assertEquals(await visible(agent.access_token), [a]);

  // Reconnexion, ajout de B : le jeton déjà émis suit aussitôt, avant même l'échange du nouveau code.
  const add = await authorize();
  const addBack = (await api(add.path, undefined, jwt)).data.redirect_url;
  assert(addBack.startsWith(callback + "?code="));
  assertEquals(await visible(agent.access_token), [a], "Auth seul ne change rien");
  await grant([{ id: a, writable: true }, { id: b, writable: false }]);
  assertEquals(await visible(agent.access_token), [a, b].sort());
  assertEquals((await review(add.id)).data, null, "demande terminée");
  const second = await exchange(addBack, add.verifier);

  // Retrait de A : refusé à toutes les sessions de l'agent, y compris l'ancienne.
  const remove = await authorize();
  await api(remove.path, undefined, jwt);
  await grant([{ id: b, writable: false }]);
  for (const session of [agent, second]) {
    assertEquals(await visible(session.access_token), [b]);
    const read = await tool(session.access_token, "calendar_entries_list", {
      calendar_id: a,
      start_date: "2026-12-01",
      end_date: "2026-12-07",
    });
    assertEquals(read.isError, true);
  }

  // Nouvelles portées, puis accord révoqué : ni présélection, ni approbation d'office.
  assertEquals((await review((await authorize("email profile")).id)).data, null);
  const revoked = await authorize();
  await rpc("agent_revoke", { client_id: client });
  assertEquals((await review(revoked.id)).data, null);
  const asked = (await api(revoked.path, undefined, jwt)).data;
  assertEquals(asked.redirect_url, undefined);
  assertEquals(asked.client.id, client);
  assertEquals(await visible(agent.access_token), []);
});
