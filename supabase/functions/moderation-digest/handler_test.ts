// Tests de l'Edge Function moderation-digest (#173 §12) : secret partagé, destinataire obligatoire, un seul e-mail par
// récapitulatif, noté seulement après un envoi accepté, contenu échappé, lot figé et clé d'idempotence stable.
import { assert, assertEquals, assertMatch } from "jsr:@std/assert@1.0.13";
import type { DeliveryOptions, Mail } from "../_shared/mail.ts";
import { type Digest, digestMail, type Report, runDigest } from "./handler.ts";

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
const BATCH = "00000000-0000-4000-8000-0000000b0001";
const batch = (reports: Report[], extra: Partial<Digest> = {}): Digest => ({
  batch_id: reports.length ? BATCH : null,
  created_at: "2026-12-08T11:07:00Z",
  reports,
  products: [],
  ...extra,
});
const database = (reports: Report[] | Digest, calls: Call[] = [], markStatus = 200) =>
(input: string | URL | Request, init?: RequestInit) => {
  const url = String(input);
  calls.push({ url, init });
  const digest = Array.isArray(reports) ? batch(reports) : reports;
  if (url.endsWith("/moderation_digest")) return Promise.resolve(Response.json(digest));
  return Promise.resolve(Response.json(digest.reports.length, { status: markStatus }));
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

Deno.test("destinataire, secret ou clé absents : 401 comme un mauvais secret, aucun appel", async () => {
  for (const missing of ["to", "secret", "key"] as const) {
    const calls: Call[] = [];
    const result = await runDigest(call(), { ...config, [missing]: undefined }, database([report(R1)], calls));
    assertEquals(result.status, 401);
    assertEquals(await result.json(), { error: "unauthorized" });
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
  assertEquals(JSON.parse(String(marked.init?.body)), { p_batch_id: BATCH });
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

Deno.test("envoyé mais pas noté : le même lot repart à l'identique, même clé, même contenu", async () => {
  // Le lot figé (moderation_digest) rend le même contenu tant qu'il n'est pas noté : Resend reconnaît un vrai renvoi
  // (même clé, même corps) et n'envoie pas de second e-mail, au lieu de répondre 409 à un corps différent.
  const digest = batch([report(R1), report(R2)], {
    products: [{
      product_id: TARGET,
      name: "Mot",
      category_id: 3,
      reports: 1,
      quarantined_at: "2026-12-08T10:00:00Z",
      banned_at: "2027-01-07T10:00:00Z",
      token: "abc-DEF_123",
    }],
  });
  const first = capture(), second = capture();
  const failed = await runDigest(call(), config, database(digest, [], 500), first.send);
  assertEquals(failed.status, 502);
  assertEquals((await failed.json()).error, "mark_failed");
  const calls: Call[] = [];
  const retried = await runDigest(call(), config, database(digest, calls), second.send);
  assertEquals(await retried.json(), { reports: 2 });
  assertEquals(first.sent[0].options.idempotencyKey, `moderation-digest/${BATCH}`);
  assertEquals(second.sent[0].options.idempotencyKey, first.sent[0].options.idempotencyKey);
  assertEquals(second.sent[0].mail, first.sent[0].mail);
  assert(calls.some((c) => c.url.endsWith("/moderation_digest_sent")), "le lot renvoyé n'est pas noté");
});

Deno.test("contenu : photo sur une ligne, HTML échappé, commandes SQL", () => {
  const mail = digestMail("equipe@example.invalid", batch([report(R1)]));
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
  const mail = digestMail("equipe@example.invalid", batch(
    [product, { ...product, id: "00000000-0000-4000-8000-0000000001a4" }, report(R1)],
    {
      products: [{
        product_id: TARGET,
        name: "Mot <choquant>",
        category_id: 3,
        reports: 2,
        quarantined_at: "2026-12-08T10:00:00Z",
        banned_at: "2027-01-07T10:00:00Z",
        token: "abc-DEF_123",
      }],
    },
  ));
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

Deno.test("signalement d'un mot hors quarantaine (plafond atteint, ou traité à la main) : détaillé dans les autres", () => {
  const visible = report("00000000-0000-4000-8000-0000000001a5", {
    kind: "product",
    target_id: "00000000-0000-4000-8000-000000000175",
    reported_user_id: null,
    blocked: false,
    snapshot: { name: "Mot visible", category_id: 2 },
  });
  const mail = digestMail("equipe@example.invalid", batch([visible]));
  assertEquals(mail.subject, "[Parcourses] Signalements : 1 nouveau");
  assertMatch(mail.text, /== Autres signalements \(1\) ==/);
  assertMatch(mail.text, /--- Signalement : produit « Mot visible »/);
  assertMatch(mail.text, /select moderation\.ban_product\('00000000-0000-4000-8000-000000000175'\);/);
  assertMatch(mail.text, /moderation\.resolve_report\('00000000-0000-4000-8000-0000000001a5'/);
});

Deno.test("plusieurs mots en quarantaine : commande de réapprobation groupée sur leur période", () => {
  const product = (id: string, at: string) => ({
    product_id: id,
    name: `Mot ${id.slice(-1)}`,
    category_id: 1,
    reports: 1,
    quarantined_at: at,
    banned_at: "2027-01-07T10:00:00Z",
    token: `tok${id.slice(-1)}`,
  });
  const mail = digestMail("equipe@example.invalid", batch([report(R1)], {
    products: [
      product("00000000-0000-4000-8000-000000000171", "2026-12-08T10:30:00Z"),
      product("00000000-0000-4000-8000-000000000172", "2026-12-08T09:15:00Z"),
    ],
  }));
  assertMatch(mail.text, /select moderation\.approve_quarantined\('2026-12-08T09:15:00Z', '2026-12-08T10:30:00Z'\);/);
  // Un seul mot : pas de commande groupée.
  const single = digestMail("equipe@example.invalid", batch([report(R1)], {
    products: [product("00000000-0000-4000-8000-000000000171", "2026-12-08T10:30:00Z")],
  }));
  assert(!single.text.includes("approve_quarantined"));
});
