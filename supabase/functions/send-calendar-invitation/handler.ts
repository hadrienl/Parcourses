import {
  deliver,
  type DeliveryOptions,
  escapeHtml,
  type Mail,
} from "../_shared/mail.ts";

export async function inviteCalendar(
  request: Request,
  config: { url: string; key: string },
  http: typeof fetch = fetch,
  send: (mail: Mail, options: DeliveryOptions) => Promise<boolean> = deliver,
): Promise<Response> {
  const json = (data: unknown, status = 200) => Response.json(data, { status });
  if (request.method !== "POST") {
    return json({ error: "method_not_allowed" }, 405);
  }
  const auth = request.headers.get("Authorization");
  if (!auth?.startsWith("Bearer ")) return json({ error: "unauthorized" }, 401);
  let args: Record<string, unknown>;
  try {
    const text = await request.text();
    if (text.length > 8192) return json({ error: "request_too_large" }, 413);
    args = JSON.parse(text);
  } catch {
    return json({ error: "invalid_body" }, 400);
  }
  if (
    !args || Array.isArray(args) || typeof args.email !== "string" ||
    typeof args.calendar_id !== "string" || typeof args.request_id !== "string"
  ) return json({ error: "invalid_body" }, 400);
  const rpc = await http(config.url + "/rest/v1/rpc/menus_execute", {
    method: "POST",
    headers: {
      apikey: config.key,
      Authorization: auth,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({ p_action: "invite", p_args: args }),
  });
  if (!rpc.ok) {
    await rpc.body?.cancel();
    return json({ error: "invitation_refused" }, rpc.status);
  }
  const invitation = await rpc.json();
  // Une reprise n’envoie pas un ancien e-mail après expiration de la fenêtre d’idempotence.
  if (
    !invitation.email || !invitation.mail_id ||
    Date.parse(invitation.mail_expires_at) < Date.now()
  ) return json({ ...invitation, sent: false });
  const sender = invitation.sender_name || "Quelqu’un";
  const rights = invitation.role === "viewer"
    ? "en lecture seule"
    : "avec le droit de modifier les menus";
  const text =
    `${sender} vous invite à partager « ${invitation.calendar_name} » dans Parcourses, ${rights}.\n\nOuvrez Parcourses, connectez-vous avec cette adresse et ouvrez « Menus » pour accepter ou refuser l’invitation. Elle est valable sept jours.\n\nSi vous n’attendiez pas cette invitation, ignorez ce message.\nConfidentialité : https://parcourses.hadrien.eu/confidentialite/`;
  const sent = await send({
    to: invitation.email,
    subject: "Invitation à partager des menus Parcourses",
    text,
    html: `<html lang="fr"><body><p>${
      escapeHtml(text).replaceAll("\n", "<br>")
    }</p></body></html>`,
  }, {
    label: "send-calendar-invitation",
    localSender: "invitations@parcourses.local",
    idempotencyKey: "calendar-" + invitation.mail_id,
  });
  // Ne pas renvoyer les métadonnées internes de routage d’e-mail aux apps.
  return json({ calendar_id: invitation.calendar_id, ok: true, sent });
}
