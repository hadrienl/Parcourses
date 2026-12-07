// MCP stateless : identité OAuth vérifiée par PostgREST et droits limités dans menus_execute.
import { handleMcp } from "./protocol.ts";
Deno.serve((request) =>
  handleMcp(request, {
    url: Deno.env.get("SUPABASE_URL")!,
    key: Deno.env.get("SUPABASE_ANON_KEY")!,
  })
);
