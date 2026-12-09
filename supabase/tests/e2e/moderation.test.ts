// Bout en bout (#173) : signaler et bloquer.
// - l'Edge Function report-content, lancée avec Deno contre la pile locale, enregistre le signalement (RPC
//   report_content avec le JWT) ; l'Edge Function moderation-digest, appelée comme par pg_cron (secret partagé),
//   l'envoie dans le récapitulatif à l'équipe (Mailpit), une seule fois ;
// - « Signaler et bloquer » fait quitter la liste du propriétaire bloqué ;
// - une nouvelle invitation du propriétaire bloqué est muette : send-invitation répond sent = true, mais aucun e-mail
//   ne part et l'invitation n'apparaît pas chez la personne qui a bloqué ;
// - un second récapitulatif sans nouveau signalement n'envoie rien.
//
// Prérequis : Supabase local démarré avec Mailpit (`supabase start`).
//
//   deno test --allow-run --allow-read --allow-env --allow-net=127.0.0.1 supabase/tests/e2e/

import { address, assert, client, emailAccount, forget, localStack, mailSentTo, type Stack } from "./stack.ts";

// Lance une Edge Function avec Deno, comme l'Edge Runtime, et attend qu'elle réponde (405 à un GET).
async function startFunction(
  stack: Stack,
  name: string,
  port: number,
  env: Record<string, string>,
): Promise<{ url: string; stop: () => Promise<void> }> {
  const child = new Deno.Command(Deno.execPath(), {
    args: ["run", "--allow-net=127.0.0.1", "--allow-env", `supabase/functions/${name}/index.ts`],
    env: {
      SUPABASE_URL: stack.url,
      SUPABASE_ANON_KEY: stack.key,
      SUPABASE_SERVICE_ROLE_KEY: stack.serviceRoleKey,
      MAILPIT_API_URL: stack.mailpit,
      ...env,
    },
    stdout: "null",
    stderr: "null",
  }).spawn();
  const url = `http://127.0.0.1:${port}`;
  for (let i = 0; i < 100; i++) {
    try {
      const probe = await fetch(url, { method: "GET" });
      await probe.body?.cancel();
      if (probe.status === 405) return { url, stop: async () => { child.kill(); await child.status; } };
    } catch {
      // Pas encore à l'écoute.
    }
    await new Promise((resolve) => setTimeout(resolve, 100));
  }
  child.kill();
  throw new Error(`${name} ne répond pas`);
}

// Nombre de messages reçus par `to` (Mailpit garde tout : on compare avant et après).
async function mailCount(mailpit: string, to: string): Promise<number> {
  const search = await fetch(`${mailpit}/api/v1/search?query=${encodeURIComponent(`to:"${to}"`)}`);
  const { messages } = (await search.json()) as { messages: unknown[] | null };
  return (messages ?? []).length;
}

Deno.test("signaler et bloquer : e-mail à l'équipe, sortie de la liste, invitation muette", async () => {
  const stack = await localStack();
  const call = client(stack);
  const team = address("team-173");
  const invite = await startFunction(stack, "send-invitation", 54990, { SEND_INVITATION_PORT: "54990" });
  const report = await startFunction(stack, "report-content", 54991, { REPORT_CONTENT_PORT: "54991" });
  const digestSecret = crypto.randomUUID();
  const digest = await startFunction(stack, "moderation-digest", 54992, {
    MODERATION_DIGEST_PORT: "54992",
    MODERATION_DIGEST_SECRET: digestSecret,
    MODERATION_EMAIL_TO: team,
  });
  const runDigest = async () => {
    const response = await fetch(digest.url, { method: "POST", headers: { Authorization: `Bearer ${digestSecret}` } });
    const body = await response.json();
    assert(response.ok, `récapitulatif : ${response.status} ${JSON.stringify(body)}`);
    return body as { reports: number };
  };
  const hadrien = await emailAccount(stack, "owner-173", "Hadrien");
  const lea = await emailAccount(stack, "member-173", "Léa");
  try {
    // La liste d'Hadrien, partagée avec Léa.
    const listId = crypto.randomUUID();
    for (const [path, body] of [["lists", { id: listId, name: "Apéro de samedi" }], ["list_items", { list_id: listId, label: "Lait" }]] as const) {
      const r = await call(`/rest/v1/${path}`, { method: "POST", token: hadrien.access_token, body: JSON.stringify(body) });
      assert(r.status === 201, `${path} : ${r.status}`);
      await r.body?.cancel();
    }
    const sendInvitation = () =>
      fetch(invite.url, {
        method: "POST",
        headers: { Authorization: `Bearer ${hadrien.access_token}` },
        body: JSON.stringify({ list_id: listId, email: lea.email }),
      });
    const invited = await sendInvitation();
    const invitedBody = await invited.json();
    assert(invited.ok && invitedBody.sent === true, `invitation : ${JSON.stringify(invitedBody)}`);
    const accepted = (await (await call("/rest/v1/rpc/accept_invitation", {
      method: "POST",
      token: lea.access_token,
      body: JSON.stringify({ p_token: (invitedBody.link as string).split("#")[1] }),
    })).json()) as { status: string }[];
    assert(accepted[0]?.status === "accepted", `acceptation : ${JSON.stringify(accepted)}`);

    // Erreurs relayées : sans JWT, cible invisible.
    const anonymousCall = await fetch(report.url, { method: "POST", body: "{}" });
    await anonymousCall.body?.cancel();
    assert(anonymousCall.status === 401, `sans JWT : ${anonymousCall.status}`);
    const hidden = await fetch(report.url, {
      method: "POST",
      headers: { Authorization: `Bearer ${lea.access_token}` },
      body: JSON.stringify({ kind: "list", target_id: crypto.randomUUID() }),
    });
    const hiddenBody = await hidden.json();
    assert(hiddenBody.error === "not_found", `cible invisible : ${hidden.status} ${JSON.stringify(hiddenBody)}`);

    // Léa signale la liste et bloque Hadrien.
    const reportedAt = new Date();
    const reported = await fetch(report.url, {
      method: "POST",
      headers: { Authorization: `Bearer ${lea.access_token}` },
      body: JSON.stringify({ kind: "list", target_id: listId, block: true }),
    });
    const reportedBody = await reported.json();
    assert(reported.ok && typeof reportedBody.report_id === "string" && reportedBody.notified === true,
      `signalement : ${reported.status} ${JSON.stringify(reportedBody)}`);
    assert(await mailCount(stack.mailpit, team) === 0, "e-mail parti avant le récapitulatif");
    const first = await runDigest();
    assert(first.reports >= 1, `récapitulatif vide : ${JSON.stringify(first)}`);
    const mail = await mailSentTo(stack.mailpit, team, reportedAt);
    assert(mail.subject.startsWith("[Parcourses] Signalements : "), `objet : ${mail.subject}`);
    assert(mail.text.includes("liste « Apéro de samedi »"), `e-mail : ${mail.text}`);
    assert(mail.text.includes("Lait") && mail.text.includes("Bloqué aussi : oui"), `e-mail : ${mail.text}`);
    assert(mail.text.includes(hadrien.user.id) && mail.text.includes(lea.user.id), "ids des comptes absents");
    assert(!mail.text.includes(hadrien.email) && !mail.text.includes(lea.email), "une adresse e-mail est dans le signalement");

    // Léa a quitté la liste d'Hadrien.
    const lists = (await (await call(`/rest/v1/lists?select=id&id=eq.${listId}`, { token: lea.access_token })).json()) as unknown[];
    assert(lists.length === 0, `liste encore visible : ${JSON.stringify(lists)}`);

    // Hadrien l'invite à nouveau : réponse d'un envoi réussi, mais rien ne part et rien n'apparaît chez Léa.
    const leaMails = await mailCount(stack.mailpit, lea.email);
    const muted = await sendInvitation();
    const mutedBody = await muted.json();
    assert(muted.ok && mutedBody.sent === true, `invitation muette : ${muted.status} ${JSON.stringify(mutedBody)}`);
    const mine = (await (await call("/rest/v1/rpc/my_invitations", { method: "POST", token: lea.access_token, body: "{}" })).json()) as unknown[];
    assert(Array.isArray(mine) && mine.length === 0, `invitation visible chez Léa : ${JSON.stringify(mine)}`);
    const tokenAccept = (await (await call("/rest/v1/rpc/accept_invitation", {
      method: "POST",
      token: lea.access_token,
      body: JSON.stringify({ p_token: (mutedBody.link as string).split("#")[1] }),
    })).json()) as { status: string }[];
    assert(tokenAccept[0]?.status === "expired", `lien d'une invitation muette : ${JSON.stringify(tokenAccept)}`);

    // Signaler Hadrien comme membre n'est plus possible : ils ne partagent plus rien.
    const again = await fetch(report.url, {
      method: "POST",
      headers: { Authorization: `Bearer ${lea.access_token}` },
      body: JSON.stringify({ kind: "member", target_id: hadrien.user.id }),
    });
    const againBody = await again.json();
    assert(againBody.error === "not_found", `membre après blocage : ${JSON.stringify(againBody)}`);

    // Attente bornée : l'e-mail muet serait parti en même temps que la réponse.
    await new Promise((resolve) => setTimeout(resolve, 1500));
    assert(await mailCount(stack.mailpit, lea.email) === leaMails, "l'invitation muette a envoyé un e-mail");
    assert((await runDigest()).reports === 0, "signalement renvoyé");

    // Page /moderation/ du site : les RPC du jeton répondent avec la seule clé publishable (rôle anon).
    for (const rpc of ["moderation_preview", "approve_product"]) {
      const response = await call(`/rest/v1/rpc/${rpc}`, { method: "POST", body: JSON.stringify({ p_token: "faux" }) });
      const body = await response.json();
      assert(body.message === "not_found", `${rpc} sans session : ${response.status} ${JSON.stringify(body)}`);
    }
    assert(await mailCount(stack.mailpit, team) === 1, "plusieurs e-mails pour un signalement");
  } finally {
    await forget(call, hadrien.access_token);
    await forget(call, lea.access_token);
    await invite.stop();
    await report.stop();
    await digest.stop();
  }
});
