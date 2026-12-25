// Accusé de réception du jumelage (#335), dans un vrai navigateur : `pairing.js` tel que publié reçoit l'adresse de
// retour, envoie `ack`, puis part aussitôt vers l'agent. Le serveur doit recevoir cet accusé malgré le départ : sinon
// la demande reste « approved » et l'app ne peut pas confirmer la connexion.
// BROWSER_BIN : navigateur Chromium à lancer (chrome-headless en local, google-chrome en CI).
import { assert, assertEquals } from "jsr:@std/assert@1";

const PAGE = `<!doctype html><meta charset="utf-8"><title>Jumelage</title>
${
  ["", "-title", "-hint", "-qr", "-code", "-copy", "-email"].map((id) => `<div id="pairing${id}"></div>`).join("")
}<a id="pairing-open"></a>
<script src="/config.js"></script><script src="/pairing.js"></script>
<script>
ParcoursesPairing.start({
  authorizationId: "a", enter() {}, leave() {}, status() {}, announce() {},
  redirect: (url) => location.assign(url),
});
</script>`;

Deno.test("Accusé de réception reçu malgré le départ vers l'agent", async () => {
  const actions: string[] = [];
  const left = Promise.withResolvers<void>(), acked = Promise.withResolvers<void>();
  const cors = {
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Headers": "apikey, content-type",
    // Autorisation redemandée à chaque appel : l'accusé n'est pas encore parti quand la page s'en va.
    "Access-Control-Max-Age": "0",
  };
  const quiet = { hostname: "127.0.0.1", port: 0, onListen() {} };
  const agent = Deno.serve(quiet, () => {
    left.resolve();
    return new Response("Retour chez l'agent", { headers: { "Content-Type": "text/plain; charset=utf-8" } });
  });
  const api = Deno.serve(quiet, async (request) => {
    if (request.method === "OPTIONS") {
      await new Promise((r) => setTimeout(r, 300));
      return new Response(null, { status: 204, headers: cors });
    }
    const { action } = await request.json();
    actions.push(action);
    if (action === "ack") acked.resolve();
    const answers: Record<string, unknown> = {
      start: { claim_secret: "s".repeat(43), code: "7K3M9QXZ", expires_in: 200, loopback: false },
      poll: { state: "approved", redirect_url: `http://127.0.0.1:${agent.addr.port}/cb?code=1` },
      ack: { state: "delivered" },
    };
    return Response.json(answers[action], { headers: cors });
  });
  const config = `const PARCOURSES_OAUTH = { url: "http://127.0.0.1:${api.addr.port}", key: "k" };`;
  const pairing = await Deno.readTextFile(new URL("../site/oauth/pairing.js", import.meta.url));
  const site = Deno.serve(quiet, (request) => {
    const files: Record<string, [string, string]> = {
      "/": ["text/html", PAGE],
      "/config.js": ["text/javascript", config],
      "/pairing.js": ["text/javascript", pairing],
    };
    const file = files[new URL(request.url).pathname];
    return file
      ? new Response(file[1], { headers: { "Content-Type": file[0] + "; charset=utf-8" } })
      : new Response(null, { status: 404 });
  });

  const profile = await Deno.makeTempDir();
  const browser = new Deno.Command(Deno.env.get("BROWSER_BIN") ?? "chrome-headless", {
    args: [
      "--headless=new",
      "--no-sandbox",
      "--no-first-run",
      "--disable-gpu",
      `--user-data-dir=${profile}`,
      "--remote-debugging-port=0",
      `http://127.0.0.1:${site.addr.port}/`,
    ],
    stdout: "null",
    stderr: "null",
  }).spawn();
  let timer: ReturnType<typeof setTimeout> | undefined;
  const within = (event: Promise<void>, ms: number) =>
    Promise.race([
      event.then(() => true),
      new Promise<boolean>((r) => {
        timer = setTimeout(() => r(false), ms);
      }),
    ]).finally(() => clearTimeout(timer));
  try {
    assert(await within(left.promise, 30_000), "la page est partie vers l'agent");
    assert(await within(acked.promise, 5_000), `accusé reçu ; appels : ${actions.join(", ")}`);
    assertEquals(actions, ["start", "poll", "ack"]);
  } finally {
    browser.kill("SIGKILL");
    await browser.status;
    await Promise.all([site.shutdown(), api.shutdown(), agent.shutdown()]);
    await Deno.remove(profile, { recursive: true }).catch(() => {});
  }
});
