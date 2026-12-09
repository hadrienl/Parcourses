import { publishableKey, secretKey } from "../_shared/keys.ts";
import { inviteCalendar } from "./handler.ts";
Deno.serve((request) =>
  inviteCalendar(request, {
    url: Deno.env.get("SUPABASE_URL")!,
    key: publishableKey()!,
    secret: secretKey(),
  })
);
