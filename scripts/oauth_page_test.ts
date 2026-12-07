// Page de consentement OAuth (#158) chargée dans un vrai navigateur : on clique, on vérifie les requêtes envoyées.
// Régression du 7 décembre 2026 (#168) : quand le navigateur refuse le stockage du site (cookies bloqués), lire
// localStorage levait une SecurityError au chargement ; aucun écouteur n'était posé et « Recevoir un code » ne
// réagissait plus. Les tests unitaires de flow.js ne chargent pas la page et ne l'avaient pas vu.
//   deno run -A npm:playwright@1.57.0 install --only-shell chromium   (une fois, ou OAUTH_TEST_CHROMIUM)
//   deno test -A scripts/oauth_page_test.ts
// OAUTH_TEST_CHROMIUM=<chemin> utilise un autre exécutable Chromium.
/// <reference lib="dom" />
import { assert, assertEquals } from "jsr:@std/assert@1";
import { chromium, type Page, type Route } from "npm:playwright@1.57.0";

const SUPABASE = "https://wqqnehsbepwpsjfvdpuh.supabase.co";
const SITE = new URL("../site", import.meta.url).pathname;
const TYPES: Record<string, string> = {
  html: "text/html; charset=utf-8",
  js: "application/javascript; charset=utf-8",
  css: "text/css; charset=utf-8",
};

// Site statique + faux récepteur 127.0.0.1 du client. ?sandbox=1 sert la page dans une origine opaque :
// l'accès à localStorage y lève la même SecurityError que lorsque l'utilisateur bloque les données du site.
function serve() {
  return Deno.serve(
    { hostname: "127.0.0.1", port: 0, onListen() {} },
    async (req) => {
      const url = new URL(req.url);
      if (url.pathname.startsWith("/callback/")) {
        return new Response("received", {
          headers: { "content-type": "text/plain" },
        });
      }
      let path = url.pathname.endsWith("/")
        ? url.pathname + "index.html"
        : url.pathname;
      path = decodeURIComponent(path);
      if (path.includes("..")) return new Response("", { status: 400 });
      try {
        const body = await Deno.readFile(SITE + path);
        const headers = new Headers({
          "content-type": TYPES[path.split(".").pop()!] ??
            "application/octet-stream",
        });
        if (url.searchParams.has("sandbox")) {
          headers.set(
            "content-security-policy",
            "sandbox allow-scripts",
          );
        }
        return new Response(body, { headers });
      } catch {
        return new Response("", { status: 404 });
      }
    },
  );
}

type Call = { method: string; path: string; body: unknown };

// Faux Supabase Auth + RPC, dans le navigateur : la page appelle les vraies URL autorisées par son CSP.
async function fakeSupabase(
  page: Page,
  receiver: string,
  otp: { status: number; body: unknown } | "offline" = {
    status: 200,
    body: {},
  },
) {
  const calls: Call[] = [];
  const json = (route: Route, data: unknown, status = 200) =>
    route.fulfill({
      status,
      contentType: "application/json",
      headers: { "access-control-allow-origin": "*" },
      body: JSON.stringify(data),
    });
  await page.route(SUPABASE + "/**", (route) => {
    const req = route.request();
    if (req.method() === "OPTIONS") {
      return route.fulfill({
        status: 204,
        headers: {
          "access-control-allow-origin": "*",
          "access-control-allow-headers": "*",
          "access-control-allow-methods": "*",
        },
      });
    }
    const url = new URL(req.url());
    const body = req.postData() ? JSON.parse(req.postData()!) : null;
    calls.push({ method: req.method(), path: url.pathname + url.search, body });
    const session = {
      access_token: "access",
      refresh_token: "refresh",
      user: { email: "marie@example.com" },
    };
    if (url.pathname === "/auth/v1/otp") {
      return otp === "offline"
        ? route.abort("internetdisconnected")
        : json(route, otp.body, otp.status);
    }
    if (url.pathname === "/auth/v1/verify") return json(route, session);
    if (url.pathname === "/auth/v1/oauth/authorizations/auth-1") {
      return json(route, {
        client: { client_id: "client-1", client_name: "Codex" },
        redirect_uri: receiver,
        scope: "openid",
      });
    }
    if (url.pathname === "/auth/v1/oauth/authorizations/auth-1/consent") {
      return json(route, { redirect_url: receiver + "?code=granted&state=s" });
    }
    if (url.pathname === "/rest/v1/rpc/menus_execute") {
      const action = (body as { p_action: string }).p_action;
      if (action === "calendars_list") {
        return json(route, {
          calendars: [{ id: "cal-1", name: "Semaine", role: "owner" }],
        });
      }
      if (action === "agent_grant") return json(route, {});
    }
    return json(route, { msg: "inattendu" }, 500);
  });
  return calls;
}

async function withPage(
  fn: (page: Page, origin: string, errors: string[]) => Promise<void>,
) {
  const server = serve();
  const browser = await chromium.launch({
    headless: true,
    executablePath: Deno.env.get("OAUTH_TEST_CHROMIUM") || undefined,
  });
  try {
    const page = await browser.newPage();
    const errors: string[] = [];
    page.on("pageerror", (e) => errors.push(e.message));
    await fn(page, `http://127.0.0.1:${server.addr.port}`, errors);
  } finally {
    await browser.close();
    await server.shutdown();
  }
}

const status = (page: Page) => page.locator("#status").textContent();

Deno.test("parcours complet : code e-mail, connexion, accord, retour vers le récepteur 127.0.0.1", () =>
  withPage(async (page, origin, errors) => {
    const receiver = origin + "/callback/codex";
    const calls = await fakeSupabase(page, receiver);
    await page.goto(origin + "/oauth/?authorization_id=auth-1");
    await page.fill("#email", "marie@example.com");
    await page.click("#send", { timeout: 5000 });
    await page.locator("#verify").waitFor({ state: "visible", timeout: 5000 });
    assertEquals(calls.find((c) => c.path === "/auth/v1/otp")?.body, {
      email: "marie@example.com",
      create_user: false,
    });
    await page.fill("#code", "123456");
    await page.click("#check");
    await page.locator("#consent").waitFor({ state: "visible", timeout: 5000 });
    assertEquals(
      await page.locator("#target").textContent(),
      "Retour vers " + new URL(receiver).host + ".",
    );
    await page.check("input[data-calendar=cal-1]");
    await page.click("#approve");
    await page.waitForURL(receiver + "?code=granted&state=s", {
      timeout: 5000,
    });
    const grant = calls.find((c) =>
      (c.body as { p_action?: string })?.p_action === "agent_grant"
    );
    assertEquals(
      (grant?.body as { p_args: { calendars: unknown } }).p_args.calendars,
      [{ id: "cal-1", writable: false }],
    );
    assertEquals(errors, []);
  }));

Deno.test("stockage du site refusé : « Recevoir un code » envoie quand même le code", () =>
  withPage(async (page, origin, errors) => {
    const calls = await fakeSupabase(page, origin + "/callback/codex");
    await page.goto(origin + "/oauth/?authorization_id=auth-1&sandbox=1");
    assertEquals(
      await page.evaluate(() => {
        try {
          return typeof globalThis.localStorage;
        } catch (e) {
          return (e as Error).name;
        }
      }),
      "SecurityError",
    );
    await page.fill("#email", "marie@example.com");
    await page.click("#send", { timeout: 5000 });
    await page.locator("#verify").waitFor({ state: "visible", timeout: 5000 });
    assert(calls.some((c) => c.path === "/auth/v1/otp"));
    assertEquals(errors, []);
  }));

Deno.test("script de la page absent : message explicite, pas de bouton actif inerte", () =>
  withPage(async (page, origin) => {
    await fakeSupabase(page, origin + "/callback/codex");
    await page.route("**/oauth/flow.js", (route) => route.abort());
    await page.goto(origin + "/oauth/?authorization_id=auth-1");
    await page.waitForFunction(
      () =>
        document.getElementById("status")?.textContent?.includes("Rechargez"),
      null,
      { timeout: 5000 },
    );
    assert(await page.locator("#send").isDisabled());
    assert((await status(page))?.includes("n’a pas pu se charger"));
  }));

// Réponse réelle de Supabase pour une adresse sans compte (création interdite), signalée le 7 décembre 2026 :
// la page n'affichait que le message brut, en anglais, en haut de page ; l'utilisateur n'a rien vu.
const OTP_DISABLED = {
  code: 422,
  error_code: "otp_disabled",
  msg: "Signups not allowed for otp",
};

for (
  const [name, otp, expected] of [
    ["adresse sans compte (422 otp_disabled)", {
      status: 422,
      body: OTP_DISABLED,
    }, "Aucun compte Parcourses n’utilise cette adresse."],
    [
      "service injoignable",
      "offline",
      "Le service Parcourses est injoignable.",
    ],
  ] as const
) {
  Deno.test(`envoi du code refusé, ${name} : message en français sous le bouton, bouton réutilisable`, () =>
    withPage(async (page, origin, errors) => {
      const calls = await fakeSupabase(page, origin + "/callback/codex", otp);
      await page.goto(origin + "/oauth/?authorization_id=auth-1");
      await page.fill("#email", "inconnu@example.com");
      await page.click("#send", { timeout: 5000 });
      const error = page.locator("#error");
      await error.waitFor({ state: "visible", timeout: 5000 });
      assert(
        (await error.textContent())?.startsWith(expected),
        await error.textContent() ?? "",
      );
      assertEquals(await error.getAttribute("role"), "alert");
      // Juste sous le bouton cliqué, pas en haut de page.
      assert(
        await page.evaluate(() =>
          document.getElementById("send")?.nextElementSibling?.id === "error"
        ),
      );
      assert(await page.locator("#verify").isHidden());
      assert(await page.locator("#send").isEnabled());
      if (otp !== "offline") {
        assertEquals(calls.filter((c) => c.path === "/auth/v1/otp").length, 1);
      }
      // Nouvel essai : le message précédent disparaît pendant la demande.
      await page.route(
        SUPABASE + "/auth/v1/otp",
        (route) =>
          route.fulfill({
            status: 200,
            contentType: "application/json",
            headers: { "access-control-allow-origin": "*" },
            body: "{}",
          }),
      );
      await page.fill("#email", "marie@example.com");
      await page.click("#send");
      await page.locator("#verify").waitFor({
        state: "visible",
        timeout: 5000,
      });
      assert(await error.isHidden());
      assertEquals(errors, []);
    }));
}
