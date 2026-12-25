// Reconnexion d'un agent déjà autorisé (#237), dans un vrai navigateur : page, styles et scripts tels que publiés, face à
// un faux Supabase. Rien ne part vers Auth ni vers l'agent avant un clic, et les droits sont écrits avant le départ.
// BROWSER_BIN : navigateur Chromium à lancer (chrome-headless en local, google-chrome en CI).
// SCREENSHOTS : dossier où garder les captures (facultatif).
import { assert, assertEquals } from "jsr:@std/assert@1";

const SITE = new URL("../site/", import.meta.url);
const TYPES: Record<string, string> = { html: "text/html", js: "text/javascript", css: "text/css", svg: "image/svg+xml" };
const quiet = { hostname: "127.0.0.1", port: 0, onListen() {} };

Deno.test("Reconnexion : choix affiché, abandon sans effet, enregistrement puis départ", async () => {
  // Appels qui comptent, dans l'ordre : lecture d'Auth (elle approuve), écriture des droits, arrivée chez l'agent.
  const calls: string[] = [];
  let rights: { calendar_id: string; writable: boolean }[] = [{ calendar_id: "a", writable: true }];
  const agent = Deno.serve(quiet, (request) => {
    if (new URL(request.url).pathname === "/cb") calls.push("agent");
    return new Response("Retour chez l'agent", { headers: { "Content-Type": "text/plain; charset=utf-8" } });
  });
  const callback = `http://127.0.0.1:${agent.addr.port}/cb`;
  const cors = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "*, authorization" };
  const api = Deno.serve(quiet, async (request) => {
    if (request.method === "OPTIONS") return new Response(null, { status: 204, headers: cors });
    const path = new URL(request.url).pathname;
    const body = request.method === "POST" ? await request.json() : {};
    let answer: unknown = {};
    if (path === "/auth/v1/token") {
      answer = { access_token: "x", refresh_token: "y", user: { email: "camille@example.invalid" } };
    } else if (path === "/rest/v1/rpc/oauth_request_review") {
      answer = { client_id: "c", client_name: "ChatGPT", redirect_uri: callback, scope: "email", grants: rights };
    } else if (path.startsWith("/auth/v1/oauth/authorizations/")) {
      calls.push("auth");
      answer = { redirect_url: callback + "?code=1" };
    } else if (body.p_action === "calendars_list") {
      answer = {
        calendars: [
          { id: "a", name: "Menus de la maison", role: "owner" },
          { id: "b", name: "Vacances en famille", role: "editor" },
          { id: "c", name: "Cantine de Lou", role: "viewer" },
        ],
      };
    } else if (body.p_action === "agent_grant") {
      calls.push("droits");
      rights = body.p_args.calendars.map((c: { id: string; writable: boolean }) => ({
        calendar_id: c.id,
        writable: c.writable,
      }));
    }
    return Response.json(answer, { headers: cors });
  });
  const backend = `http://127.0.0.1:${api.addr.port}`;
  const site = Deno.serve(quiet, async (request) => {
    const path = new URL(request.url).pathname;
    if (path === "/oauth/config.js") {
      return new Response(`const PARCOURSES_OAUTH = { url: "${backend}", key: "k" };`, {
        headers: { "Content-Type": "text/javascript" },
      });
    }
    const name = path.slice(1) + (path.endsWith("/") ? "index.html" : "");
    const type = TYPES[name.split(".").at(-1)!];
    const file = type && await Deno.readTextFile(new URL(name, SITE)).catch(() => null);
    // La règle CSP de la page reste active : seule l'adresse du serveur change.
    return file
      ? new Response(file.replaceAll(/https:\/\/[a-z]+\.supabase\.co/g, backend), {
        headers: { "Content-Type": type + "; charset=utf-8" },
      })
      : new Response(null, { status: 404 });
  });

  const profile = await Deno.makeTempDir();
  const browser = new Deno.Command(Deno.env.get("BROWSER_BIN") ?? "chrome-headless", {
    args: ["--headless=new", "--no-sandbox", "--no-first-run", "--disable-gpu", `--user-data-dir=${profile}`,
      "--remote-debugging-port=0", "about:blank"],
    stdout: "null",
    stderr: "null",
  }).spawn();
  let socket: WebSocket | undefined;
  try {
    const until = async <T>(what: string, read: () => Promise<T> | T): Promise<NonNullable<T>> => {
      for (const end = Date.now() + 20_000; Date.now() < end;) {
        const value = await Promise.resolve().then(read).catch(() => null);
        if (value) return value;
        await new Promise((r) => setTimeout(r, 50));
      }
      throw new Error("Attendu en vain : " + what + " ; appels : " + calls.join(", "));
    };
    const port = await until("navigateur", async () =>
      (await Deno.readTextFile(profile + "/DevToolsActivePort")).split("\n")[0]);
    const target = await until("onglet", async () =>
      (await (await fetch(`http://127.0.0.1:${port}/json`)).json()).find((t: { type: string }) => t.type === "page"));
    const ws = socket = new WebSocket(target.webSocketDebuggerUrl);
    await new Promise((r) => ws.onopen = r);
    let sent = 0;
    const waiting = new Map<number, (v: Record<string, unknown>) => void>();
    const errors: string[] = [];
    ws.onmessage = ({ data }) => {
      const message = JSON.parse(data);
      if (message.id) waiting.get(message.id)?.(message.result ?? {});
      else if (message.method === "Runtime.exceptionThrown") errors.push(JSON.stringify(message.params));
      else if (message.method === "Log.entryAdded" && message.params.entry.source === "security") {
        errors.push(message.params.entry.text);
      }
    };
    const cdp = (method: string, params = {}) =>
      // deno-lint-ignore no-explicit-any
      new Promise<any>((r) => {
        waiting.set(++sent, r);
        ws.send(JSON.stringify({ id: sent, method, params }));
      });
    const js = async (expression: string) =>
      (await cdp("Runtime.evaluate", { expression, returnByValue: true })).result?.value;
    for (const domain of ["Page", "Runtime", "Log"]) await cdp(domain + ".enable");
    const page = `http://127.0.0.1:${site.addr.port}/oauth/`;
    // Session gardée d'une connexion précédente : le cas où la page repartait sans rien montrer.
    await cdp("Page.navigate", { url: page });
    await until("page", () => js("!!globalThis.ParcoursesOAuthFlow"));
    const open = async (id: string) => {
      await js(`ParcoursesOAuthFlow.saveSession(localStorage,{refresh_token:"r",email:"camille@example.invalid"},Date.now())`);
      await cdp("Page.navigate", { url: page + "?authorization_id=" + id });
      await until("choix des calendriers", () =>
        js(`location.search.includes(${JSON.stringify(id)})&&!document.getElementById("consent").hidden`));
    };
    const visible = (id: string) => js(`document.getElementById("${id}").checkVisibility()`);
    const checked = () =>
      js(`[...document.querySelectorAll("#calendars input:checked")].map(c=>c.dataset.calendar+":"+(c.closest(".calendar").querySelector("select")?.value??"read")).join()`);
    const click = (selector: string) => js(`document.querySelector(${JSON.stringify(selector)}).click()`);

    await open("un");
    assertEquals(await js(`document.getElementById("client").textContent`), "ChatGPT est déjà autorisé");
    assertEquals(await js("document.activeElement.id"), "client", "focus sur le titre");
    assertEquals(await checked(), "a:write");
    assertEquals(await Promise.all(["approve", "keep", "deny", "doubt"].map(visible)), [true, true, false, true]);

    // 320 px, téléphone et ordinateur, clair et sombre : rien ne déborde.
    const shots = Deno.env.get("SCREENSHOTS");
    for (const width of [320, 390, 1024]) {
      for (const scheme of ["light", "dark"]) {
        await cdp("Emulation.setDeviceMetricsOverride", { width, height: 800, deviceScaleFactor: 1, mobile: false });
        await cdp("Emulation.setEmulatedMedia", { features: [{ name: "prefers-color-scheme", value: scheme }] });
        assert(await js("document.documentElement.scrollWidth<=innerWidth"), `débordement à ${width} px`);
        if (shots) {
          const { data } = await cdp("Page.captureScreenshot", { captureBeyondViewport: true });
          await Deno.writeFile(`${shots}/${width}-${scheme}.png`, Uint8Array.from(atob(data), (c) => c.charCodeAt(0)));
        }
      }
    }

    // Page abandonnée, cases changées : ni Auth, ni droits, ni agent.
    await click(`[data-calendar="b"]`);
    await open("deux");
    assertEquals(calls, []);
    assertEquals(await checked(), "a:write");

    // Garder, malgré une case changée.
    await click(`[data-calendar="b"]`);
    await click("#keep");
    await until("retour après « Garder »", () => calls.includes("agent"));
    assertEquals(calls.splice(0), ["auth", "agent"]);
    assertEquals(rights, [{ calendar_id: "a", writable: true }]);

    // Ajout de B, retrait de A.
    await cdp("Page.navigate", { url: page });
    await until("page", () => js("!!globalThis.ParcoursesOAuthFlow"));
    await open("trois");
    await click(`[data-calendar="a"]`);
    await click(`[data-calendar="b"]`);
    await click("#approve");
    await until("retour après « Enregistrer »", () => calls.includes("agent"));
    assertEquals(calls, ["auth", "droits", "agent"]);
    assertEquals(rights, [{ calendar_id: "b", writable: false }]);
    assertEquals(errors, [], "erreur de script ou règle CSP");
  } finally {
    socket?.close();
    browser.kill("SIGKILL");
    await browser.status;
    await Promise.all([site.shutdown(), api.shutdown(), agent.shutdown()]);
    await Deno.remove(profile, { recursive: true }).catch(() => {});
  }
});
