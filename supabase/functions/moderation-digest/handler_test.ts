// Tests de l'Edge Function moderation-digest (#173 §12) : secret partagé, destinataire obligatoire, un seul e-mail par
// récapitulatif, noté seulement après un envoi accepté, contenu échappé, clé d'idempotence stable.
import { assert, assertEquals, assertMatch, assertNotEquals } from "jsr:@std/assert@1.0.13";
import type { DeliveryOptions, Mail } from "../_shared/mail.ts";
import { digestMail, type Report, runDigest } from "./handler.ts";

const config = { url: "https://test.supabase.co", key: "sb_secret_test", secret: "partagé", to: "equipe@example.invalid" };
const TARGET = "00000000-0000-4000-8000-000000000173";
const report = (id: string, extra: Partial<Report> = {}): Report => ({
  id,
  created_at: "2026-12-08T10:00:00Z",
  kind: "list",
  target_id: TARGET,
  reporter_id: "00000000-0000-4000-8000-0000000000a1",
  reported_user_id: "00000000-0000-4000-8000-0000000000b1",
  snapshot: { name: "Apéro\nde <samedi>", items: ["Chips", "<b>Olives</b>"] },
  blocked: true,
  reporter_is_review_account: false,
  ...extra,
});
const R1 = "00000000-0000-4000-8000-0000000001a1";
const R2 = "00000000-0000-4000-8000-0000000001a2";
const call = (secret = "partagé") =>
  new Request("https://test.invalid", { method: "POST", headers: { Authorization: `Bearer ${secret}` }, body: "{}" });

type Call = { url: string; init?: RequestInit };
const database = (reports: Report[], calls: Call[] = [], markStatus = 200) =>
(input: string | URL | Request, init?: RequestInit) => {
  const url = String(input);
  calls.push({ url, init });
  if (url.endsWith("/moderation_digest")) return Promise.resolve(Response.json({ reports }));
  return Promise.resolve(Response.json(reports.length, { status: markStatus }));
};
const capture = (accept = true) => {
  const sent: { mail: Mail; options: DeliveryOptions }[] = [];
  const send = (mail: Mail, options: DeliveryOptions) => {
    sent.push({ mail, options });
    return Promise.resolve(accept);
  };
  return { sent, send };
};

Deno.test("mauvais secret : 401, aucun appel", async () => {
  const calls: Call[] = [];
  const result = await runDigest(call("autre"), config, database([report(R1)], calls));
  assertEquals(result.status, 401);
  assertEquals(calls.length, 0);
});

Deno.test("destinataire, secret ou clé absents : 500 misconfigured, aucun appel", async () => {
  for (const missing of ["to", "secret", "key"] as const) {
    const calls: Call[] = [];
    const result = await runDigest(call(), { ...config, [missing]: undefined }, database([report(R1)], calls));
    assertEquals(result.status, 500);
    const body = await result.json();
    assertEquals(body, { error: "misconfigured" });
    assertEquals(calls.length, 0);
  }
});

Deno.test("rien à envoyer : aucun e-mail", async () => {
  const { sent, send } = capture();
  const result = await runDigest(call(), config, database([]), send);
  assertEquals(await result.json(), { reports: 0 });
  assertEquals(sent.length, 0);
});

Deno.test("un seul e-mail pour tous les signalements, puis noté avec la clé de service", async () => {
  const calls: Call[] = [];
  const { sent, send } = capture();
  const result = await runDigest(call(), config, database([report(R1), report(R2, { kind: "member", snapshot: { display_name: "Bruno" } })], calls), send);
  assertEquals(await result.json(), { reports: 2 });
  assertEquals(sent.length, 1);
  assertEquals(sent[0].mail.to, "equipe@example.invalid");
  assertEquals(sent[0].mail.subject, "[Parcourses] Signalements : 2 nouveaux");
  const marked = calls.find((c) => c.url.endsWith("/moderation_digest_sent"));
  assert(marked, "envoi non noté");
  assertEquals(JSON.parse(String(marked.init?.body)), { p_report_ids: [R1, R2] });
  assertEquals((marked.init?.headers as Record<string, string>).apikey, "sb_secret_test");
  // L'adresse privée n'apparaît jamais dans la réponse.
  assert(!JSON.stringify(await (await runDigest(call(), config, database([report(R1)]), capture().send)).json()).includes("@"));
});

Deno.test("envoi refusé : 502, rien n'est noté", async () => {
  const calls: Call[] = [];
  const result = await runDigest(call(), config, database([report(R1)], calls), capture(false).send);
  assertEquals(result.status, 502);
  assert(!calls.some((c) => c.url.endsWith("/moderation_digest_sent")), "un envoi refusé a été noté");
});

Deno.test("clé d'idempotence : mêmes ids, même clé, dans n'importe quel ordre", async () => {
  const a = capture(), b = capture(), c = capture();
  await runDigest(call(), config, database([report(R1), report(R2)]), a.send);
  await runDigest(call(), config, database([report(R2), report(R1)]), b.send);
  await runDigest(call(), config, database([report(R1)]), c.send);
  assertMatch(a.sent[0].options.idempotencyKey!, /^moderation-digest\/[0-9a-f]{32}$/);
  assertEquals(a.sent[0].options.idempotencyKey, b.sent[0].options.idempotencyKey);
  assertNotEquals(a.sent[0].options.idempotencyKey, c.sent[0].options.idempotencyKey);
});

Deno.test("contenu : photo sur une ligne, HTML échappé, commandes SQL", () => {
  const mail = digestMail("equipe@example.invalid", { reports: [report(R1)] }, new Date("2026-12-08T11:07:00Z"));
  assertEquals(mail.subject, "[Parcourses] Signalements : 1 nouveau");
  assertMatch(mail.text, /--- Signalement : liste « Apéro de <samedi> »/);
  assertMatch(mail.text, /Bloqué aussi : oui/);
  assertMatch(mail.text, /moderation\.resolve_report\('00000000-0000-4000-8000-0000000001a1'/);
  assertMatch(mail.text, /delete from sharing\.blocks/);
  assert(!mail.html.includes("<b>Olives"), "HTML non échappé");
});

Deno.test("mots en quarantaine : regroupés, lien de confirmation avec le jeton dans le fragment", () => {
  const product = report("00000000-0000-4000-8000-0000000001a3", {
    kind: "product",
    reported_user_id: null,
    blocked: false,
    snapshot: { name: "Mot <choquant>", category_id: 3 },
  });
  const mail = digestMail("equipe@example.invalid", {
    reports: [product, { ...product, id: "00000000-0000-4000-8000-0000000001a4" }, report(R1)],
    products: [{
      product_id: TARGET,
      name: "Mot <choquant>",
      category_id: 3,
      reports: 2,
      quarantined_at: "2026-12-08T10:00:00Z",
      banned_at: "2027-01-07T10:00:00Z",
      token: "abc-DEF_123",
    }],
  }, new Date("2026-12-08T11:07:00Z"));
  assertEquals(mail.subject, "[Parcourses] Signalements : 3 nouveaux, 1 mot en quarantaine");
  assertMatch(mail.text, /« Mot <choquant> » \(catégorie 3\), 2 signalements\./);
  assertMatch(mail.text, /https:\/\/parcourses\.hadrien\.eu\/moderation\/#abc-DEF_123/);
  assertMatch(mail.text, /banni le 7 janvier 2027/);
  assertMatch(mail.text, /moderation\.ban_product\('00000000-0000-4000-8000-000000000173'\)/);
  assertMatch(mail.text, /== Autres signalements \(1\) ==/);
  // Les signalements du mot ne sont pas détaillés un par un.
  assert(!mail.text.includes("0000000001a3"), "signalement de produit détaillé");
  assert(mail.html.includes('<a href="https://parcourses.hadrien.eu/moderation/#abc-DEF_123">'), "lien non cliquable");
  assert(!mail.html.includes("<choquant>"), "HTML non échappé");
});
