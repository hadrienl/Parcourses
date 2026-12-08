import { publishableKey, secretKey } from "../_shared/keys.ts";
import { reportContent } from "./handler.ts";

// Destinataire des signalements (#173) : secret REPORTS_TO, sinon l'adresse publiée dans l'app et sur le site.
const DEFAULT_REPORTS_TO = "parcourses@hadrien.eu";

const handle = (request: Request) =>
  reportContent(request, {
    url: Deno.env.get("SUPABASE_URL") ?? "",
    key: publishableKey() ?? "",
    secret: secretKey(),
    to: Deno.env.get("REPORTS_TO") || DEFAULT_REPORTS_TO,
  });

// REPORT_CONTENT_PORT : seulement pour le test de bout en bout, qui lance la fonction avec Deno contre la pile locale.
const port = Deno.env.get("REPORT_CONTENT_PORT");
if (port) {
  Deno.serve({ port: Number(port), hostname: "127.0.0.1" }, handle);
} else {
  Deno.serve(handle);
}
