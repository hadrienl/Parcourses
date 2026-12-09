import { assertEquals, assertMatch } from "jsr:@std/assert@1.0.13";
import { inviteCalendar } from "./handler.ts";
const config = { url: "https://test.supabase.co", key: "public", secret: "sb_secret_test" };
const request = () =>
  new Request("https://test.invalid", {
    method: "POST",
    headers: { Authorization: "Bearer user" },
    body: JSON.stringify({
      calendar_id: "calendar",
      request_id: "request",
      email: "input@example.invalid",
    }),
  });
const invitation = () =>
  Response.json({
    calendar_id: "calendar",
    email: "stored@example.invalid",
    mail_id: "request",
    mail_expires_at: new Date(Date.now() + 60000).toISOString(),
    calendar_name: "<script>test</script>",
    sender_name: "Léa",
    role: "viewer",
  });
// Base simulée : l'invitation, puis la réponse de invitation_mail_muted (#173).
const database = (muted: Response, calls: string[] = []) => (input: string | URL | Request) => {
  const url = String(input);
  calls.push(url);
  return Promise.resolve(url.endsWith("/invitation_mail_muted") ? muted : invitation());
};
Deno.test("Invitation sans identité : aucun envoi", async () => {
  const result = await inviteCalendar(
    new Request("https://test.invalid", { method: "POST" }),
    config,
  );
  assertEquals(result.status, 401);
});
Deno.test("Invitation refusée en base : aucun envoi", async () => {
  let sent = false;
  const result = await inviteCalendar(
    request(),
    config,
    () =>
      Promise.resolve(Response.json({ error: "forbidden" }, { status: 403 })),
    () => {
      sent = true;
      return Promise.resolve(true);
    },
  );
  assertEquals(result.status, 403);
  assertEquals(sent, false);
});
Deno.test("Adresse fournie par la base, HTML échappé et envoi idempotent", async () => {
  let recipient = "", html = "", key = "";
  const calls: string[] = [];
  const result = await inviteCalendar(
    request(),
    config,
    database(Response.json(false), calls),
    (mail, options) => {
      recipient = mail.to;
      html = mail.html;
      key = options.idempotencyKey!;
      return Promise.resolve(true);
    },
  );
  assertEquals(recipient, "stored@example.invalid");
  assertMatch(html, /&lt;script&gt;/);
  assertEquals(key, "calendar-request");
  assertEquals((await result.json()).sent, true);
  assertEquals(calls.length, 2);
});
Deno.test("Blocage (#173) : invitation muette, réponse d'un envoi réussi", async () => {
  let sent = false;
  const result = await inviteCalendar(
    request(),
    config,
    database(Response.json(true)),
    () => {
      sent = true;
      return Promise.resolve(true);
    },
  );
  assertEquals(sent, false);
  assertEquals(await result.json(), { calendar_id: "calendar", ok: true, sent: true });
});
Deno.test("Blocage (#173) : vérification impossible, rien ne part", async () => {
  let sent = false;
  const result = await inviteCalendar(
    request(),
    config,
    database(new Response("", { status: 500 })),
    () => {
      sent = true;
      return Promise.resolve(true);
    },
  );
  assertEquals(sent, false);
  assertEquals((await result.json()).sent, false);
});
Deno.test("Sans clé de service : refus avant tout appel", async () => {
  const calls: string[] = [];
  const result = await inviteCalendar(
    request(),
    { url: config.url, key: config.key },
    database(Response.json(false), calls),
  );
  assertEquals(result.status, 500);
  assertEquals(calls.length, 0);
});
