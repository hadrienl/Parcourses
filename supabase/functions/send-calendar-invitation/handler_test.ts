import { assertEquals, assertMatch } from "jsr:@std/assert@1.0.13";
import { inviteCalendar } from "./handler.ts";
const config = { url: "https://test.supabase.co", key: "public" };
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
  const result = await inviteCalendar(
    request(),
    config,
    () =>
      Promise.resolve(Response.json({
        calendar_id: "calendar",
        email: "stored@example.invalid",
        mail_id: "request",
        mail_expires_at: new Date(Date.now() + 60000).toISOString(),
        calendar_name: "<script>test</script>",
        sender_name: "Léa",
        role: "viewer",
      })),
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
});
