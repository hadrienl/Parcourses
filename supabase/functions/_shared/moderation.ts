// Invitation « muette » (#173) : entre deux comptes qui se sont bloqués, l'invitation est enregistrée comme d'habitude
// et l'expéditeur reçoit la réponse d'un envoi réussi, mais l'e-mail ne part pas. La base seule le sait :
// public.invitation_mail_muted, réservée à la clé de service (l'expéditeur, qui appelle les RPC avec son JWT, ne peut
// pas l'interroger, donc ne peut pas apprendre qu'il est bloqué).

import { keyHeaders } from "./keys.ts";

// Vrai : ne pas envoyer. Lève une erreur si la base ne répond pas : l'appelant n'envoie pas, et répond sent = false.
export async function invitationMailMuted(
  http: typeof fetch,
  config: { url: string; secret: string },
  kind: "list" | "calendar",
  targetId: string,
  email: string,
): Promise<boolean> {
  const response = await http(`${config.url}/rest/v1/rpc/invitation_mail_muted`, {
    method: "POST",
    headers: { ...keyHeaders(config.secret), "Content-Type": "application/json" },
    body: JSON.stringify({ p_kind: kind, p_target_id: targetId, p_email: email }),
  });
  if (!response.ok) {
    await response.body?.cancel();
    throw new Error(`invitation_mail_muted : ${response.status}`);
  }
  return (await response.json()) !== false;
}
