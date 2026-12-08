// Tests de l'Edge Function report-content (#173) : erreurs relayées, signalement gardé si l'e-mail échoue, pas de
// second e-mail pour un signalement renvoyé, contenu de l'e-mail.
import { assert, assertEquals, assertMatch } from "jsr:@std/assert@1.0.13";
import { reportContent } from "./handler.ts";

const config = { url: "https://test.supabase.co", key: "public", secret: "sb_secret_test", to: "team@example.invalid" };
const TARGET = "00000000-0000-4000-8000-000000000173";
const REPORT = "00000000-0000-4000-8000-0000000001a1";
const request = (body: unknown = { kind: "list", target_id: TARGET, block: true }) =>
  new Request("https://test.invalid", {
    method: "POST",
    headers: { Authorization: "Bearer user" },
    body: JSON.stringify(body),
  });
const report = (extra: Record<string, unknown> = {}) => ({
  id: REPORT,
  created_at: "2026-12-08T10:00:00Z",
  kind: "list",
  target_id: TARGET,
  reporter_id: "00000000-0000-4000-8000-0000000000a1",
  reported_user_id: "00000000-0000-4000-8000-0000000000b1",
  snapshot: { name: "Apéro\nde <samedi>", items: ["Chips", "<b>Olives</b>"] },
  blocked: true,
  reporter_is_review_account: false,
  already_notified: false,
  ...extra,
});
// Base simulée : report_content, puis report_mail.
const database = (mail: () => Response, calls: { url: string; init?: RequestInit }[] = []) =>
(input: string | URL | Request, init?: RequestInit) => {
  const url = String(input);
  calls.push({ url, init });
  return Promise.resolve(url.endsWith("/report_content") ? Response.json(REPORT) : mail());
};

Deno.test("sans JWT : 401, aucun appel", async () => {
  const calls: { url: string }[] = [];
  const result = await reportContent(
    new Request("https://test.invalid", { method: "POST", body: "{}" }),
    config,
    database(() => Response.json(report()), calls),
  );
  assertEquals(result.status, 401);
  assertEquals(calls.length, 0);
});

Deno.test("corps invalide, type inconnu, id mal formé : refus sans appel", async () => {
  const calls: { url: string }[] = [];
  const http = database(() => Response.json(report()), calls);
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

Deno.test("signalement envoyé à l'équipe : arguments, clé de service, e-mail échappé", async () => {
  const calls: { url: string; init?: RequestInit }[] = [];
  let sent: { to: string; subject: string; text: string; html: string } | undefined;
  let key = "";
  const result = await reportContent(request(), config, database(() => Response.json(report()), calls), (mail, options) => {
    sent = mail;
    key = options.idempotencyKey!;
    return Promise.resolve(true);
  });
  assertEquals(await result.json(), { report_id: REPORT, notified: true });
  assertEquals(JSON.parse(String(calls[0].init?.body)), { p_kind: "list", p_target_id: TARGET, p_block: true });
  assertEquals((calls[0].init?.headers as Record<string, string>).Authorization, "Bearer user");
  assertEquals((calls[1].init?.headers as Record<string, string>).apikey, "sb_secret_test");
  assert(sent);
  assertEquals(sent.to, "team@example.invalid");
  assertEquals(sent.subject, "[Parcourses] Signalement : liste « Apéro de <samedi> »");
  assertMatch(sent.text, /Bloqué aussi : oui/);
  assertMatch(sent.text, /- Olives|<b>Olives<\/b>/);
  assertMatch(sent.text, /moderation\.resolve_report\('00000000-0000-4000-8000-0000000001a1'/);
  assertMatch(sent.text, /delete from sharing\.blocks/);
  assert(!sent.html.includes("<b>Olives"), "HTML non échappé");
  assertEquals(key, `report-${REPORT}`);
});

Deno.test("e-mail refusé : le signalement existe, notified = false, envoi non noté", async () => {
  const calls: { url: string }[] = [];
  const result = await reportContent(request(), config, database(() => Response.json(report()), calls), () => Promise.resolve(false));
  assertEquals(await result.json(), { report_id: REPORT, notified: false });
  assert(!calls.some((c) => c.url.endsWith("/report_mail_sent")), "un envoi refusé a été noté");
});

Deno.test("e-mail accepté : envoi noté avec la clé de service", async () => {
  const calls: { url: string; init?: RequestInit }[] = [];
  await reportContent(request(), config, database(() => Response.json(report()), calls), () => Promise.resolve(true));
  const marked = calls.find((c) => c.url.endsWith("/report_mail_sent"));
  assert(marked, "envoi non noté");
  assertEquals(JSON.parse(String(marked.init?.body)), { p_report_id: REPORT });
  assertEquals((marked.init?.headers as Record<string, string>).apikey, "sb_secret_test");
});

Deno.test("lecture du signalement impossible ou clé absente : notified = false, sans erreur", async () => {
  const failing = await reportContent(request(), config, database(() => new Response("", { status: 500 })));
  assertEquals(await failing.json(), { report_id: REPORT, notified: false });
  const noSecret = await reportContent(request(), { ...config, secret: undefined }, database(() => Response.json(report())));
  assertEquals(await noSecret.json(), { report_id: REPORT, notified: false });
});

Deno.test("signalement renvoyé (déjà notifié) : pas de second e-mail", async () => {
  let sent = false;
  const result = await reportContent(
    request(),
    config,
    database(() => Response.json(report({ already_notified: true }))),
    () => {
      sent = true;
      return Promise.resolve(true);
    },
  );
  assertEquals(sent, false);
  assertEquals(await result.json(), { report_id: REPORT, notified: true });
});

Deno.test("produit : objet et commande de dépublication", async () => {
  let text = "", subject = "";
  await reportContent(
    request({ kind: "product", target_id: TARGET }),
    config,
    database(() =>
      Response.json(report({ kind: "product", reported_user_id: null, blocked: false, snapshot: { name: "Mot", category_id: 3 } }))
    ),
    (mail) => {
      text = mail.text;
      subject = mail.subject;
      return Promise.resolve(true);
    },
  );
  assertEquals(subject, "[Parcourses] Signalement : produit « Mot »");
  assertMatch(text, /catalog\.unpublish_product\('00000000-0000-4000-8000-000000000173'\)/);
  assert(!text.includes("banned_until"), "pas de compte à bannir pour un produit");
});

Deno.test("plafond global atteint (mail_wanted = false) : pas d'e-mail, notified = false", async () => {
  let sent = false;
  const calls: { url: string }[] = [];
  const result = await reportContent(
    request(),
    config,
    database(() => Response.json(report({ mail_wanted: false })), calls),
    () => {
      sent = true;
      return Promise.resolve(true);
    },
  );
  assertEquals(sent, false);
  assertEquals(await result.json(), { report_id: REPORT, notified: false });
  assert(!calls.some((c) => c.url.endsWith("/report_mail_sent")), "envoi noté sans e-mail");
});
