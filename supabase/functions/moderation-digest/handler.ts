// Edge Function moderation-digest (#173 §12) : récapitulatif horaire des signalements, en un seul e-mail à l'équipe.
//
// Appelée chaque heure par pg_cron (job moderation-hourly, fonction moderation.request_digest, via pg_net), seulement
// s'il y a un signalement à envoyer : POST avec Authorization: Bearer <MODERATION_DIGEST_SECRET>, corps ignoré. La
// passerelle ne vérifie pas de JWT (verify_jwt = false) : le secret partagé, comparé en temps constant, est le seul
// accès. Sans secret, sans clé de service ou sans destinataire configurés, la fonction refuse tout, avec la même
// réponse 401 qu'un mauvais secret : un inconnu n'apprend pas si les secrets sont posés.
//
// Destinataire : secret MODERATION_EMAIL_TO, une adresse privée posée dans les secrets des Edge Functions. Elle n'est
// écrite ni dans le dépôt, ni dans une réponse, ni dans les journaux.
// Lit moderation_digest (clé de service : jamais d'adresse e-mail, des ids de comptes et la photo), un lot figé dont
// le contenu ne change pas tant qu'il n'est pas noté envoyé ; envoie un seul e-mail, puis note le lot
// (moderation_digest_sent). Un envoi refusé n'est pas noté : le même lot repart l'heure suivante. Une note perdue après
// un envoi accepté : le même lot repart à l'identique, avec la même clé d'idempotence (l'id du lot), et Resend ne
// l'envoie pas une seconde fois dans les 24 h. Réponse 200 { reports } (nombre de signalements envoyés).
// Mots du catalogue en quarantaine (#173 §12) : regroupés par mot, chacun avec un lien vers la page de confirmation du
// site (APPROVE_URL, jeton dans le fragment). La page n'agit qu'au clic sur son bouton : un préchargement du lien ne
// change rien. Les jetons ne sont jamais journalisés.

import { keyHeaders } from "../_shared/keys.ts";
import { deliver, type DeliveryOptions, escapeHtml, type Mail } from "../_shared/mail.ts";

// approveUrl : page /moderation/ du site ; le jeton est ajouté en fragment (#…), jamais envoyé à l'hébergeur.
export type DigestConfig = { url: string; key?: string; secret?: string; to?: string; approveUrl?: string };

export const APPROVE_URL = "https://parcourses.hadrien.eu/moderation/";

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

// Mot en quarantaine parmi les signalements du récapitulatif, avec un jeton d'approbation neuf.
export type QuarantinedProduct = {
  product_id: string;
  name: string;
  category_id: number | null;
  reports: number;
  quarantined_at: string;
  banned_at: string;
  token: string;
};

// batch_id : id du lot figé (nul s'il n'y a rien à envoyer) ; created_at : date du lot, en tête de l'e-mail.
export type Digest = { batch_id?: string | null; created_at?: string; reports: Report[]; products?: QuarantinedProduct[] };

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
      // Mot resté visible (plafond de quarantaines atteint) ou déjà traité à la main.
      lines.push(`select moderation.ban_product('${target}');`);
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

const dayFr = (value: string) =>
  new Intl.DateTimeFormat("fr-FR", { dateStyle: "long", timeZone: "Europe/Paris" }).format(new Date(value));

function productLines(product: QuarantinedProduct, approveUrl: string): string[] {
  const reports = `${product.reports} signalement${product.reports > 1 ? "s" : ""}`;
  return [
    `« ${oneLine(product.name)} » (catégorie ${product.category_id ?? "aucune"}), ${reports}.`,
    `  Masqué depuis le ${dayFr(product.quarantined_at)} ; banni le ${dayFr(product.banned_at)} sans réponse.`,
    `  Réapprouver (page de confirmation) : ${approveUrl}#${product.token}`,
    `  Bannir tout de suite : select moderation.ban_product('${product.product_id}');`,
    "",
  ];
}

export function digestMail(to: string, digest: Digest, approveUrl = APPROVE_URL): Mail {
  const count = digest.reports.length;
  const products = digest.products ?? [];
  // Les signalements d'un mot en quarantaine sont regroupés par mot ; tous les autres sont détaillés un par un, dont
  // ceux d'un mot resté visible (plafond atteint) ou déjà traité.
  const grouped = new Set(products.map((product) => product.product_id));
  const others = digest.reports.filter((report) => report.kind !== "product" || !grouped.has(report.target_id));
  const first = products.reduce((min, p) => (p.quarantined_at < min ? p.quarantined_at : min), products[0]?.quarantined_at ?? "");
  const last = products.reduce((max, p) => (p.quarantined_at > max ? p.quarantined_at : max), "");
  const plural = (n: number, suffix: string) => (n > 1 ? suffix : "");
  const quarantine = products.length
    ? `, ${products.length} mot${plural(products.length, "s")} en quarantaine`
    : "";
  const subject = `[Parcourses] Signalements : ${count} nouveau${plural(count, "x")}${quarantine}`;
  const text = [
    `Récapitulatif du ${dateFr(digest.created_at ?? new Date())}.`,
    "À traiter sous 24 h après chaque signalement.",
    "",
    ...(products.length
      ? [
        `== Mots du catalogue en quarantaine (${products.length}) : masqués pour tous depuis le premier signalement ==`,
        "Sans réapprobation, chacun est banni au bout de 30 jours.",
        "",
        ...products.flatMap((product) => productLines(product, approveUrl)),
        ...(products.length > 1
          ? [
            "Signalement en masse ? Tout réapprouver d'un coup (éditeur SQL) :",
            `  select moderation.approve_quarantined('${first}', '${last}');`,
            "",
          ]
          : []),
      ]
      : []),
    ...(others.length ? [`== Autres signalements (${others.length}) ==`, "", ...others.flatMap(reportLines)] : []),
  ].join("\n");
  // Liens cliquables : seuls ceux de la page d'approbation, dont le jeton n'a que des caractères sûrs.
  const escaped = escapeHtml(text);
  const prefix = escapeHtml(approveUrl);
  const linked = escaped.replace(
    new RegExp(`${prefix.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")}#[A-Za-z0-9_-]+`, "g"),
    (url) => `<a href="${url}">${url}</a>`,
  );
  const html = `<!doctype html>
<html lang="fr"><head><meta charset="utf-8"><title>${escapeHtml(subject)}</title></head>
<body><pre style="white-space:pre-wrap;font-family:ui-monospace,Menlo,monospace;font-size:14px">${linked}</pre></body></html>`;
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

export async function runDigest(
  request: Request,
  config: DigestConfig,
  http: typeof fetch = fetch,
  send: (mail: Mail, options: DeliveryOptions) => Promise<boolean> = deliver,
): Promise<Response> {
  if (request.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const authorization = request.headers.get("Authorization") ?? "";
  if (!config.url || !config.key || !config.secret || !config.to) {
    console.error("moderation-digest : configuration incomplète");
    return json({ error: "unauthorized" }, 401);
  }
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
  const count = digest.reports?.length ?? 0;
  if (count === 0 || !digest.batch_id) return json({ reports: 0 });

  const delivered = await send(digestMail(config.to, digest, config.approveUrl || APPROVE_URL), {
    label: "moderation-digest",
    localSender: "signalements@parcourses.local",
    // Le lot ne change pas d'un essai à l'autre : même contenu, même clé.
    idempotencyKey: `moderation-digest/${digest.batch_id}`,
  });
  // Refusé : rien n'est noté, les signalements repartent l'heure suivante.
  if (!delivered) return json({ error: "send_failed" }, 502);

  for (let attempt = 0; attempt < 3; attempt++) {
    if (attempt > 0) await new Promise((resolve) => setTimeout(resolve, 1000));
    try {
      const marked = await rpc("moderation_digest_sent", { p_batch_id: digest.batch_id });
      await marked.body?.cancel();
      if (marked.ok) return json({ reports: count });
    } catch {
      // Réseau : nouvel essai.
    }
  }
  // Envoyé mais pas noté : le même lot repart l'heure suivante, sans second e-mail grâce à la clé d'idempotence.
  console.error("moderation-digest : envoi non noté");
  return json({ error: "mark_failed", reports: count }, 502);
}
