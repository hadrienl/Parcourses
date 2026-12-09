import { secretKey } from "../_shared/keys.ts";
import { runDigest } from "./handler.ts";

// Secrets des Edge Functions : MODERATION_DIGEST_SECRET (le même que moderation_digest_secret dans Vault) et
// MODERATION_EMAIL_TO (adresse privée de l'équipe, jamais écrite dans le dépôt). Voir docs/hosted-supabase.md.
const handle = (request: Request) =>
  runDigest(request, {
    url: Deno.env.get("SUPABASE_URL") ?? "",
    key: secretKey(),
    secret: Deno.env.get("MODERATION_DIGEST_SECRET"),
    to: Deno.env.get("MODERATION_EMAIL_TO"),
    // Pour les tests seulement : la page /moderation/ du site sinon.
    approveUrl: Deno.env.get("MODERATION_APPROVE_URL"),
  });

// MODERATION_DIGEST_PORT : seulement pour le test de bout en bout, qui lance la fonction avec Deno contre la pile locale.
const port = Deno.env.get("MODERATION_DIGEST_PORT");
if (port) {
  Deno.serve({ port: Number(port), hostname: "127.0.0.1" }, handle);
} else {
  Deno.serve(handle);
}
