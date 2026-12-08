// Edge Function moderation-digest (#173 §12) : récapitulatif horaire des signalements, en un seul e-mail à l'équipe.
//
// Appelée chaque heure par pg_cron (job moderation-hourly, fonction moderation.request_digest, via pg_net), seulement
// s'il y a un signalement à envoyer : POST avec Authorization: Bearer <MODERATION_DIGEST_SECRET>, corps ignoré. La
// passerelle ne vérifie pas de JWT (verify_jwt = false) : le secret partagé, comparé en temps constant, est le seul
// accès. Sans secret, sans clé de service ou sans destinataire configurés, la fonction refuse tout.
//
// Destinataire : secret MODERATION_EMAIL_TO, une adresse privée posée dans les secrets des Edge Functions. Elle n'est
// écrite ni dans le dépôt, ni dans une réponse, ni dans les journaux.
// Lit moderation_digest (clé de service : jamais d'adresse e-mail, des ids de comptes et la photo), envoie un seul
// e-mail, puis note les signalements envoyés (moderation_digest_sent). Un envoi refusé n'est pas noté : les signalements
// repartent l'heure suivante. Une note perdue après un envoi accepté : la clé d'idempotence de Resend (les ids envoyés)
// empêche le second e-mail pendant 24 h. Réponse 200 { reports } (nombre de signalements envoyés).

import { keyHeaders } from "../_shared/keys.ts";
import { deliver, type DeliveryOptions, escapeHtml, type Mail } from "../_shared/mail.ts";

export type DigestConfig = { url: string; key?: string; secret?: string; to?: string };

export type Report = {
  id: string;
  created_at: string;
  kind: string;
  target_id: string;
  reporter_id: string | null;
  reported_user_id: string | null;
  snapshot: Record<string, unknown>;
  blocked: boolean;
  reporter_is_review_account: boolean;
};

export type Digest = { reports: Report[] };

const REQUEST_TIMEOUT_MS = 10_000;

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

const dateFr = (value: string | Date) =>
  new Intl.DateTimeFormat("fr-FR", { dateStyle: "full", timeStyle: "short", timeZone: "Europe/Paris" })
    .format(new Date(value));

// Texte saisi par d'autres comptes : sur une ligne, sans caractère de contrôle, borné.
const oneLine = (value: unknown, max = 200): string =>
  typeof value === "string" ? value.replace(/[\p{Cc}\p{Zl}\p{Zp}\s]+/gu, " ").trim().slice(0, max) : "";

function titleOf(report: Report): string {
  const s = report.snapshot;
  const name = oneLine(s.name) || oneLine(s.target_name) || oneLine(s.display_name) || "sans nom";
  switch (report.kind) {
    case "list":
      return `liste « ${name} »`;
    case "calendar":
      return `calendrier « ${name} »`;
    case "invitation":
      return `invitation de ${oneLine(s.sender_name) || "Quelqu'un"} (« ${name} »)`;
    case "member":
      return `membre ${name}`;
    default:
      return `produit « ${name} »`;
  }
}

// Ce que voyait la personne, ligne par ligne.
function snapshotLines(report: Report): string[] {
  const s = report.snapshot;
  const labels = (value: unknown) =>
    Array.isArray(value) ? value.map((v) => `  - ${oneLine(v) || "(vide)"}`) : [];
  switch (report.kind) {
    case "list": {
      const items = labels(s.items);
      return [`Liste : ${oneLine(s.name)}`, `Articles (${items.length}, 50 au plus) :`, ...items];
    }
    case "calendar": {
      const recipes = labels(s.recipes);
      return [`Calendrier : ${oneLine(s.name)}`, `Recettes (${recipes.length}, 50 au plus) :`, ...recipes];
    }
    case "invitation":
      return [
        `Invitation à ${s.kind === "calendar" ? "un calendrier" : "une liste"} : ${oneLine(s.target_name)}`,
        `Expéditeur : ${oneLine(s.sender_name) || "(sans prénom)"}`,
      ];
    case "member":
      return [
        `Membre : ${oneLine(s.display_name) || "(sans prénom)"}`,
        `En commun : ${oneLine(s.list_or_calendar_name) || "(rien)"}`,
      ];
    default:
      return [`Libellé : ${oneLine(s.name)}`, `Catégorie : ${s.category_id ?? "(aucune)"}`];
  }
}

// Commandes à lancer dans l'éditeur SQL du projet, recopiées dans docs/hosted-supabase.md (« Modération »).
function commandLines(report: Report): string[] {
  const id = report.id;
  const target = report.target_id;
  const lines = ["-- Retirer le contenu"];
  switch (report.kind) {
    case "list":
      lines.push(`delete from public.lists where id = '${target}';`);
      break;
    case "calendar":
      lines.push(`delete from menus.calendars where id = '${target}';`);
      break;
    case "invitation":
      lines.push(
        `update sharing.list_invitations set revoked_at = now() where id = '${target}' and revoked_at is null;`,
        `delete from menus.invitations where id = '${target}';`,
      );
      break;
    case "member":
      lines.push("-- (un prénom : bannir ou supprimer le compte ci-dessous)");
      break;
    default:
      lines.push(`select catalog.unpublish_product('${target}');`);
  }
  if (report.reported_user_id) {
    const user = report.reported_user_id;
    lines.push(
      "-- Bannir le compte signalé (et fermer ses sessions)",
      `update auth.users set banned_until = 'infinity' where id = '${user}';`,
      `delete from auth.sessions where user_id = '${user}';`,
      "-- Ou supprimer le compte signalé",
      `select accounts.delete_account('${user}');`,
    );
    if (report.blocked && report.reporter_id) {
      lines.push(
        "-- Débloquer, si la personne le demande",
        `delete from sharing.blocks where blocker_id = '${report.reporter_id}' and blocked_id = '${user}';`,
      );
    }
  }
  lines.push(
    "-- Clore : 'removed' (contenu retiré), 'banned' (compte banni) ou 'dismissed' (sans suite)",
    `select moderation.resolve_report('${id}', 'dismissed');`,
  );
  return lines;
}

function reportLines(report: Report): string[] {
  return [
    `--- Signalement : ${titleOf(report)}`,
    `Signalement ${report.id}, ${dateFr(report.created_at)}`,
    `Bloqué aussi : ${report.blocked ? "oui" : "non"}`,
    ...(report.reporter_is_review_account ? ["Envoyé par le compte de revue des stores (App Review, Play)."] : []),
    "Ce que voyait la personne :",
    ...snapshotLines(report),
    `Compte signalé : ${report.reported_user_id ?? "(aucun)"}`,
    `Compte signalant : ${report.reporter_id ?? "(supprimé)"}`,
    `Cible : ${report.target_id}`,
    "Commandes SQL (éditeur SQL du projet) :",
    ...commandLines(report),
    "",
  ];
}

export function digestMail(to: string, digest: Digest, now = new Date()): Mail {
  const count = digest.reports.length;
  const subject = `[Parcourses] Signalements : ${count} nouveau${count > 1 ? "x" : ""}`;
  const text = [
    `Récapitulatif du ${dateFr(now)}.`,
    "À traiter sous 24 h après chaque signalement.",
    "",
    ...digest.reports.flatMap(reportLines),
  ].join("\n");
  const html = `<!doctype html>
<html lang="fr"><head><meta charset="utf-8"><title>${escapeHtml(subject)}</title></head>
<body><pre style="white-space:pre-wrap;font-family:ui-monospace,Menlo,monospace;font-size:14px">${escapeHtml(text)}</pre></body></html>`;
  return { to, subject, text, html };
}

// Comparaison en temps constant, sur des empreintes de même longueur.
async function sameSecret(given: string, expected: string): Promise<boolean> {
  const digest = async (value: string) =>
    new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value)));
  const [a, b] = await Promise.all([digest(given), digest(expected)]);
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a[i] ^ b[i];
  return diff === 0;
}

// Clé d'idempotence de Resend : les ids envoyés, triés. Le même récapitulatif renvoyé dans les 24 h ne part pas deux fois.
async function idempotencyKey(ids: string[]): Promise<string> {
  const bytes = new Uint8Array(
    await crypto.subtle.digest("SHA-256", new TextEncoder().encode([...ids].sort().join(","))),
  );
  return `moderation-digest/${Array.from(bytes.slice(0, 16), (b) => b.toString(16).padStart(2, "0")).join("")}`;
}

export async function runDigest(
  request: Request,
  config: DigestConfig,
  http: typeof fetch = fetch,
  send: (mail: Mail, options: DeliveryOptions) => Promise<boolean> = deliver,
): Promise<Response> {
  if (request.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  if (!config.url || !config.key || !config.secret || !config.to) return json({ error: "misconfigured" }, 500);
  const authorization = request.headers.get("Authorization") ?? "";
  if (!authorization.startsWith("Bearer ") || !(await sameSecret(authorization.slice(7), config.secret))) {
    return json({ error: "unauthorized" }, 401);
  }
  await request.body?.cancel();

  const rpc = (name: string, body: unknown) =>
    http(`${config.url}/rest/v1/rpc/${name}`, {
      method: "POST",
      headers: { ...keyHeaders(config.key!), "Content-Type": "application/json" },
      body: JSON.stringify(body),
      signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
    });

  let digest: Digest;
  try {
    const response = await rpc("moderation_digest", {});
    if (!response.ok) {
      await response.body?.cancel();
      console.error("moderation-digest : lecture impossible", response.status);
      return json({ error: "digest_failed" }, 502);
    }
    digest = (await response.json()) as Digest;
  } catch {
    console.error("moderation-digest : lecture impossible (réseau)");
    return json({ error: "digest_failed" }, 502);
  }
  const ids = digest.reports.map((report) => report.id);
  if (ids.length === 0) return json({ reports: 0 });

  const delivered = await send(digestMail(config.to, digest), {
    label: "moderation-digest",
    localSender: "signalements@parcourses.local",
    idempotencyKey: await idempotencyKey(ids),
  });
  // Refusé : rien n'est noté, les signalements repartent l'heure suivante.
  if (!delivered) return json({ error: "send_failed" }, 502);

  for (let attempt = 0; attempt < 3; attempt++) {
    if (attempt > 0) await new Promise((resolve) => setTimeout(resolve, 1000));
    try {
      const marked = await rpc("moderation_digest_sent", { p_report_ids: ids });
      await marked.body?.cancel();
      if (marked.ok) return json({ reports: ids.length });
    } catch {
      // Réseau : nouvel essai.
    }
  }
  // Envoyé mais pas noté : renvoyé l'heure suivante, sans second e-mail grâce à la clé d'idempotence.
  console.error("moderation-digest : envoi non noté");
  return json({ error: "mark_failed", reports: ids.length }, 502);
}
