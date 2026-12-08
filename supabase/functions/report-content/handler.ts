// Edge Function report-content (#173, contrat figé §4) : enregistre un signalement, puis prévient l'équipe par e-mail.
//
// POST { kind, target_id, block? } avec le JWT de l'utilisateur. Tous les contrôles (visibilité de la cible, plafond,
// blocage) sont faits en SQL par la RPC report_content, appelée avec ce JWT. Puis la fonction lit le signalement par
// report_mail (clé de service seulement : jamais d'adresse e-mail, des ids de comptes), l'envoie à REPORTS_TO, puis
// note l'envoi (report_mail_sent) : un envoi refusé repart quand l'app renvoie le même signalement.
// Réponse 200 { report_id, notified } : notified = false si l'e-mail n'est pas parti, le signalement existe quand même.
// Un signalement renvoyé tel quel (même cible, encore ouvert) ne repart pas : notified = true.
// Erreurs de la RPC relayées { error, code } avec leur statut HTTP : invalid_kind, not_found, invalid_block,
// report_limit ; toute autre devient rpc_failed.

import { keyHeaders } from "../_shared/keys.ts";
import { deliver, type DeliveryOptions, escapeHtml, type Mail } from "../_shared/mail.ts";

export type ReportConfig = { url: string; key: string; secret?: string; to: string };

type Report = {
  id: string;
  created_at: string;
  kind: string;
  target_id: string;
  reporter_id: string | null;
  reported_user_id: string | null;
  snapshot: Record<string, unknown>;
  blocked: boolean;
  reporter_is_review_account: boolean;
  already_notified: boolean;
  // Faux au-delà des plafonds globaux d'e-mails (report_content) : le signalement existe, l'e-mail ne part pas.
  mail_wanted: boolean;
};

const KINDS = new Set(["list", "calendar", "invitation", "member", "product"]);
const KNOWN_ERRORS = new Set(["invalid_kind", "not_found", "invalid_block", "report_limit"]);
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

// Texte saisi par d'autres comptes : sur une ligne, sans caractère de contrôle, borné.
const oneLine = (value: unknown, max = 200): string =>
  typeof value === "string" ? value.replace(/[\p{Cc}\p{Zl}\p{Zp}\s]+/gu, " ").trim().slice(0, max) : "";

const KIND_LABELS: Record<string, string> = {
  list: "liste",
  calendar: "calendrier",
  invitation: "invitation",
  member: "membre",
  product: "produit du catalogue",
};

function subjectOf(report: Report): string {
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

export function reportMail(to: string, report: Report): Mail {
  const subject = `[Parcourses] Signalement : ${subjectOf(report)}`.slice(0, 200);
  const date = new Intl.DateTimeFormat("fr-FR", {
    dateStyle: "full",
    timeStyle: "short",
    timeZone: "Europe/Paris",
  }).format(new Date(report.created_at));
  const text = [
    `Signalement ${report.id}`,
    `Type : ${KIND_LABELS[report.kind] ?? report.kind}`,
    `Date : ${date}`,
    `Bloqué aussi : ${report.blocked ? "oui" : "non"}`,
    ...(report.reporter_is_review_account ? ["Envoyé par le compte de revue des stores (App Review, Play)."] : []),
    "",
    "Ce que voyait la personne :",
    ...snapshotLines(report),
    "",
    `Compte signalé : ${report.reported_user_id ?? "(aucun)"}`,
    `Compte signalant : ${report.reporter_id ?? "(supprimé)"}`,
    `Cible : ${report.target_id}`,
    "",
    "À traiter sous 24 h. Commandes SQL (éditeur SQL du projet) :",
    ...commandLines(report),
  ].join("\n");
  const html = `<!doctype html>
<html lang="fr"><head><meta charset="utf-8"><title>${escapeHtml(subject)}</title></head>
<body><pre style="white-space:pre-wrap;font-family:ui-monospace,Menlo,monospace;font-size:14px">${escapeHtml(text)}</pre></body></html>`;
  return { to, subject, text, html };
}

export async function reportContent(
  request: Request,
  config: ReportConfig,
  http: typeof fetch = fetch,
  send: (mail: Mail, options: DeliveryOptions) => Promise<boolean> = deliver,
): Promise<Response> {
  if (request.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const authorization = request.headers.get("Authorization");
  if (!authorization?.startsWith("Bearer ")) return json({ error: "unauthorized" }, 401);

  let body: { kind?: unknown; target_id?: unknown; block?: unknown };
  try {
    const text = await request.text();
    if (text.length > 4096) return json({ error: "request_too_large" }, 413);
    body = JSON.parse(text);
  } catch {
    return json({ error: "invalid_body" }, 400);
  }
  if (!body || typeof body !== "object" || Array.isArray(body)) return json({ error: "invalid_body" }, 400);
  const block = body.block ?? false;
  if (typeof body.kind !== "string" || typeof body.target_id !== "string" || typeof block !== "boolean") {
    return json({ error: "invalid_body" }, 400);
  }
  // Mêmes réponses que la RPC pour un type ou un id mal formés.
  if (!KINDS.has(body.kind)) return json({ error: "invalid_kind", code: "P0001" }, 400);
  if (!UUID.test(body.target_id)) return json({ error: "not_found", code: "P0001" }, 400);
  if (!config.url || !config.key) return json({ error: "misconfigured" }, 500);

  const rpc = await http(`${config.url}/rest/v1/rpc/report_content`, {
    method: "POST",
    headers: { apikey: config.key, Authorization: authorization, "Content-Type": "application/json" },
    body: JSON.stringify({ p_kind: body.kind, p_target_id: body.target_id, p_block: block }),
  });
  const payload = await rpc.text();
  if (!rpc.ok) {
    let error: { message?: string; code?: string } = {};
    try {
      error = JSON.parse(payload);
    } catch {
      // Réponse non JSON : seul le statut est relayé.
    }
    const message = error.message && KNOWN_ERRORS.has(error.message) ? error.message : "rpc_failed";
    return json({ error: message, code: error.code ?? null }, rpc.status);
  }
  const reportId = JSON.parse(payload) as string;

  // Le signalement est enregistré : désormais, tout échec ne fait que notified = false.
  let notified = false;
  try {
    if (!config.secret) throw new Error("clé de service absente");
    const details = await http(`${config.url}/rest/v1/rpc/report_mail`, {
      method: "POST",
      headers: { ...keyHeaders(config.secret), "Content-Type": "application/json" },
      body: JSON.stringify({ p_report_id: reportId }),
    });
    if (!details.ok) {
      await details.body?.cancel();
      throw new Error(`report_mail : ${details.status}`);
    }
    const report = (await details.json()) as Report | null;
    if (!report) throw new Error("report_mail : signalement introuvable");
    if (report.already_notified) {
      notified = true;
    } else if (report.mail_wanted === false) {
      console.error("report-content : plafond d'e-mails atteint, signalement enregistré sans e-mail");
    } else {
      notified = await send(reportMail(config.to, report), {
        label: "report-content",
        localSender: "signalements@parcourses.local",
        idempotencyKey: `report-${report.id}`,
      });
      // Noté seulement après un envoi accepté : un envoi refusé repart à la reprise du signalement.
      if (notified) {
        const marked = await http(`${config.url}/rest/v1/rpc/report_mail_sent`, {
          method: "POST",
          headers: { ...keyHeaders(config.secret), "Content-Type": "application/json" },
          body: JSON.stringify({ p_report_id: reportId }),
        });
        await marked.body?.cancel();
        if (!marked.ok) console.error("report-content : envoi non noté", marked.status);
      }
    }
  } catch (error) {
    console.error("report-content : e-mail à l'équipe impossible", error instanceof Error ? error.message : "erreur");
  }
  return json({ report_id: reportId, notified });
}
