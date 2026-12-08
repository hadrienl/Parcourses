import { publishableKey } from "../_shared/keys.ts";
import { reportContent } from "./handler.ts";

const handle = (request: Request) =>
  reportContent(request, {
    url: Deno.env.get("SUPABASE_URL") ?? "",
    key: publishableKey() ?? "",
  });

// REPORT_CONTENT_PORT : seulement pour le test de bout en bout, qui lance la fonction avec Deno contre la pile locale.
const port = Deno.env.get("REPORT_CONTENT_PORT");
if (port) {
  Deno.serve({ port: Number(port), hostname: "127.0.0.1" }, handle);
} else {
  Deno.serve(handle);
}
