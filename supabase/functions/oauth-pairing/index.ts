// Jumelage d'une demande OAuth avec l'app (#158, lot 2). Sans OAUTH_PAIRING_SECRET : 503, la page garde le code e-mail.
import { publishableKey } from "../_shared/keys.ts";
import { handlePairing } from "./handler.ts";

Deno.serve((request) =>
  handlePairing(request, {
    url: Deno.env.get("SUPABASE_URL") ?? "",
    anonKey: publishableKey() ?? "",
    serviceKey: Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "",
    secret: Deno.env.get("OAUTH_PAIRING_SECRET") ?? "",
    origins: (Deno.env.get("OAUTH_PAIRING_ORIGINS") ??
      "https://parcourses.hadrien.eu").split(","),
  })
);
