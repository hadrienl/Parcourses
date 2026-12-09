// Page /moderation/ du site (#173 §8 et §12) : jeton lu dans le fragment, aperçu sans effet, réapprobation au clic
// seulement, états affichés, et aucune fuite du jeton (ni dans une URL, ni en Referer, ni en cookie).
//   deno test --allow-read scripts/moderation_page_test.ts
import { assert, assertEquals } from "jsr:@std/assert@1";

await import("../site/moderation/review.js");
// deno-lint-ignore no-explicit-any
const m = (globalThis as any).ParcoursesModeration;

const config = { url: "https://example.supabase.co", key: "sb_publishable_test" };
const token = "A".repeat(20) + "_-" + "b".repeat(21);

type Call = { url: string; init: RequestInit };
function fakeFetch(respond: (rpc: string) => Response | Promise<Response>) {
  const calls: Call[] = [];
  const fn = (url: string, init: RequestInit) => {
    calls.push({ url, init });
    return Promise.resolve(respond(url.split("/").pop()!));
  };
  return { fn, calls };
}
const ok = (body: unknown) => new Response(JSON.stringify(body), { status: 200 });
const notFound = () => new Response(JSON.stringify({ code: "P0001", message: "not_found" }), { status: 400 });

Deno.test("jeton : 43 caractères base64url, avec ou sans #", () => {
  assertEquals(m.tokenFrom("#" + token), token);
  assertEquals(m.tokenFrom(token), token);
  for (const bad of ["", "#", "#abc", "#" + token.slice(1), "#" + token + "A", "#" + token.slice(1) + "=", null]) {
    assertEquals(m.tokenFrom(bad), null);
  }
});

Deno.test("aperçu : moderation_preview seulement, jeton dans le corps du POST, sans Referer ni cookie", async () => {
  const { fn, calls } = fakeFetch(() => ok({ name: "Lait d'avoine", status: "quarantined" }));
  const result = await m.preview(config, fn, token);
  assertEquals(result, { kind: "ok", name: "Lait d'avoine", status: "quarantined" });
  assertEquals(calls.length, 1);
  assertEquals(calls[0].url, "https://example.supabase.co/rest/v1/rpc/moderation_preview");
  assert(!calls[0].url.includes(token));
  assertEquals(calls[0].init.method, "POST");
  assertEquals(JSON.parse(calls[0].init.body as string), { p_token: token });
  assertEquals(calls[0].init.credentials, "omit");
  assertEquals(calls[0].init.referrerPolicy, "no-referrer");
  assertEquals((calls[0].init.headers as Record<string, string>).Authorization, undefined);
});

Deno.test("réapprobation : approve_product, au clic seulement", async () => {
  const { fn, calls } = fakeFetch(() => ok({ name: "Lait d'avoine", status: "approved" }));
  const result = await m.approve(config, fn, token);
  assertEquals(calls.map((c) => c.url.split("/").pop()), ["approve_product"]);
  assertEquals(m.view(result, true).title, "« Lait d'avoine » est de nouveau proposé.");
});

Deno.test("états : à réapprouver, déjà réapprouvé, banni, lien invalide ou expiré, erreur réseau", async () => {
  const quarantined = m.view({ kind: "ok", name: "Lait d'avoine", status: "quarantined" }, false);
  assertEquals(quarantined.title, "Réapprouver « Lait d'avoine » ?");
  assertEquals(quarantined.action, "approve");

  const already = m.view({ kind: "ok", name: "Lait d'avoine", status: "approved" }, false);
  assertEquals(already.title, "Ce mot a déjà été réapprouvé.");
  assertEquals(already.action, null);

  assertEquals(m.view({ kind: "ok", name: "X", status: "banned" }, false).title, "Ce mot a été banni.");
  assertEquals(m.view({ kind: "ok", name: "X", status: "banned" }, true).action, null);

  const { fn } = fakeFetch(notFound);
  const invalid = await m.preview(config, fn, token);
  assertEquals(invalid, { kind: "invalid" });
  assertEquals(m.view(invalid, false).title, "Lien invalide ou expiré.");
  assertEquals(m.view(null, false).title, "Lien invalide ou expiré.");

  const offline = await m.preview(config, () => Promise.reject(new TypeError("offline")), token);
  assertEquals(offline, { kind: "network" });
  assertEquals(m.view(offline, true).action, "retry");

  const failing = fakeFetch(() => new Response("oops", { status: 503 }));
  assertEquals(await m.approve(config, failing.fn, token), { kind: "network" });
});

Deno.test("page : aucun appel à un tiers, jeton retiré de l'adresse, Referer coupé", () => {
  const html = Deno.readTextFileSync("site/moderation/index.html");
  assert(html.includes('<meta name="referrer" content="no-referrer">'));
  assert(html.includes('name="robots" content="noindex'));
  const csp = /Content-Security-Policy" content="([^"]+)"/.exec(html)?.[1] ?? "";
  assertEquals(/connect-src ([^;]+)/.exec(csp)?.[1], "https://wqqnehsbepwpsjfvdpuh.supabase.co");
  assert(csp.includes("default-src 'none'"));
  const config = Deno.readTextFileSync("site/moderation/config.js");
  assert(config.includes('"url": "https://wqqnehsbepwpsjfvdpuh.supabase.co"'));
  assert(/"key": "sb_publishable_/.test(config), "clé publishable seulement");
  const page = Deno.readTextFileSync("site/moderation/page.js");
  assert(page.includes('history.replaceState(null, "", location.pathname)'));
  assert(!/console\.|localStorage|sessionStorage|document\.cookie/.test(page + Deno.readTextFileSync("site/moderation/review.js")));
});
