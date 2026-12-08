// Edge Function report-content (#173, contrat figé §4) : enregistre un signalement.
//
// POST { kind, target_id, block? } avec le JWT de l'utilisateur. Tous les contrôles (visibilité de la cible, plafond,
// blocage, quarantaine d'un mot du catalogue) sont faits en SQL par la RPC report_content, appelée avec ce JWT.
// L'équipe est prévenue par le récapitulatif horaire (Edge Function moderation-digest, #173 §12) : cette fonction
// n'envoie plus d'e-mail. Réponse 200 { report_id, notified } ; notified vaut toujours true (le signalement est confié
// au récapitulatif), gardé pour le contrat des apps.
// Erreurs de la RPC relayées { error, code } avec leur statut HTTP : invalid_kind, not_found, invalid_block,
// report_limit ; toute autre devient rpc_failed.

export type ReportConfig = { url: string; key: string };

const KINDS = new Set(["list", "calendar", "invitation", "member", "product"]);
const KNOWN_ERRORS = new Set(["invalid_kind", "not_found", "invalid_block", "report_limit"]);
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

export async function reportContent(
  request: Request,
  config: ReportConfig,
  http: typeof fetch = fetch,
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
  return json({ report_id: JSON.parse(payload) as string, notified: true });
}
