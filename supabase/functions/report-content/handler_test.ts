// Tests de l'Edge Function report-content (#173) : validation, erreurs relayées, appel de la RPC avec le JWT, aucun
// e-mail (le récapitulatif horaire s'en charge, #173 §12).
import { assertEquals } from "jsr:@std/assert@1.0.13";
import { reportContent } from "./handler.ts";

const config = { url: "https://test.supabase.co", key: "public" };
const TARGET = "00000000-0000-4000-8000-000000000173";
const REPORT = "00000000-0000-4000-8000-0000000001a1";
const LIST_REPORT = { kind: "list", target_id: TARGET, block: true };
const request = (body: unknown = LIST_REPORT) =>
  new Request("https://test.invalid", {
    method: "POST",
    headers: { Authorization: "Bearer user" },
    body: JSON.stringify(body),
  });
const database = (calls: { url: string; init?: RequestInit }[] = []) =>
(input: string | URL | Request, init?: RequestInit) => {
  calls.push({ url: String(input), init });
  return Promise.resolve(Response.json(REPORT));
};

Deno.test("sans JWT : 401, aucun appel", async () => {
  const calls: { url: string }[] = [];
  const result = await reportContent(
    new Request("https://test.invalid", { method: "POST", body: "{}" }),
    config,
    database(calls),
  );
  assertEquals(result.status, 401);
  assertEquals(calls.length, 0);
});

Deno.test("corps invalide, type inconnu, id mal formé : refus sans appel", async () => {
  const calls: { url: string }[] = [];
  const http = database(calls);
  assertEquals((await reportContent(request({ kind: "list" }), config, http)).status, 400);
  assertEquals((await reportContent(request({ kind: "list", target_id: TARGET, block: "oui" }), config, http)).status, 400);
  assertEquals(await (await reportContent(request({ kind: "photo", target_id: TARGET }), config, http)).json(), {
    error: "invalid_kind",
    code: "P0001",
  });
  assertEquals((await (await reportContent(request({ kind: "list", target_id: "x" }), config, http)).json()).error, "not_found");
  assertEquals(calls.length, 0);
});

Deno.test("erreurs de la RPC relayées, les autres masquées", async () => {
  for (const [message, expected] of [["report_limit", "report_limit"], ["not_found", "not_found"], ["invalid_block", "invalid_block"], ["détail interne", "rpc_failed"]]) {
    const result = await reportContent(
      request(),
      config,
      () => Promise.resolve(Response.json({ message, code: "P0001" }, { status: 400 })),
    );
    assertEquals(result.status, 400);
    assertEquals(await result.json(), { error: expected, code: "P0001" });
  }
});

Deno.test("signalement enregistré : RPC avec le JWT, un seul appel, notified = true", async () => {
  const calls: { url: string; init?: RequestInit }[] = [];
  const result = await reportContent(request(), config, database(calls));
  assertEquals(await result.json(), { report_id: REPORT, notified: true });
  assertEquals(calls.length, 1);
  assertEquals(calls[0].url, "https://test.supabase.co/rest/v1/rpc/report_content");
  assertEquals(JSON.parse(String(calls[0].init?.body)), { p_kind: "list", p_target_id: TARGET, p_block: true });
  const headers = calls[0].init?.headers as Record<string, string>;
  assertEquals(headers.Authorization, "Bearer user");
  assertEquals(headers.apikey, "public");
});
