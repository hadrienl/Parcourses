import { assertEquals, assertMatch } from "jsr:@std/assert@1.0.13";
import { handleMcp } from "./protocol.ts";
const config = { url: "https://test.supabase.co", key: "test-public" };
const call = (body: unknown, token = true) =>
  new Request("https://test.supabase.co/functions/v1/menus-mcp", {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      ...(token ? { Authorization: "Bearer test-token" } : {}),
    },
    body: JSON.stringify(body),
  });
Deno.test("MCP sans jeton : challenge OAuth avec URL des métadonnées", async () => {
  const r = await handleMcp(
    call({ jsonrpc: "2.0", id: 1, method: "initialize" }, false),
    config,
  );
  assertEquals(r.status, 401);
  assertMatch(r.headers.get("WWW-Authenticate")!, /oauth-protected-resource/);
});
Deno.test("Métadonnées : aucune authentification ni donnée utilisateur requise", async () => {
  const r = await handleMcp(
    new Request(
      "https://test.supabase.co/functions/v1/menus-mcp/.well-known/oauth-protected-resource",
    ),
    config,
  );
  const data = await r.json();
  assertEquals(
    data.resource,
    "https://test.supabase.co/functions/v1/menus-mcp",
  );
  assertEquals(data.authorization_servers, [config.url + "/auth/v1"]);
});
Deno.test("JWT refusé par la base : aucune liste d’outils ni initialisation", async () => {
  const r = await handleMcp(
    call({ jsonrpc: "2.0", id: 1, method: "tools/list" }),
    config,
    () =>
      Promise.resolve(Response.json({ message: "denied" }, { status: 403 })),
  );
  assertEquals(r.status, 403);
});
Deno.test("CRUD : paramètres transmis sans clé privilégiée et erreur métier conservée", async () => {
  const seen: string[] = [];
  const http: typeof fetch = (_input, init) => {
    const args = JSON.parse(String(init?.body));
    seen.push(args.p_action);
    assertEquals(
      new Headers(init?.headers).get("Authorization"),
      "Bearer test-token",
    );
    return Promise.resolve(
      args.p_action === "calendars_list"
        ? Response.json({ calendars: [] })
        : Response.json({ message: "revision_conflict", code: "40001" }, {
          status: 409,
        }),
    );
  };
  const r = await handleMcp(
    call({
      jsonrpc: "2.0",
      id: 3,
      method: "tools/call",
      params: {
        name: "calendar_entry_delete",
        arguments: {
          calendar_id: "id",
          id: "entry",
          request_id: "req",
          expected_revision: 1,
        },
      },
    }),
    config,
    http,
  );
  const data = await r.json();
  assertEquals(data.result.isError, true);
  assertEquals(
    JSON.parse(data.result.content[0].text).error,
    "revision_conflict",
  );
  assertEquals(seen, ["calendars_list", "entry_delete"]);
});
Deno.test("Argument inconnu : pas d’écriture envoyée à la base", async () => {
  let calls = 0;
  const r = await handleMcp(
    call({
      jsonrpc: "2.0",
      id: 1,
      method: "tools/call",
      params: {
        name: "calendar_entry_get",
        arguments: { calendar_id: "x", id: "y", extra: true },
      },
    }),
    config,
    () => {
      calls++;
      return Promise.resolve(Response.json({ calendars: [] }));
    },
  );
  assertEquals((await r.json()).error.code, -32602);
  assertEquals(calls, 1);
});
