import {
  assert,
  assertEquals,
  assertMatch,
  assertStringIncludes,
} from "jsr:@std/assert@1.0.13";
import {
  handleMcp,
  recipeSchema,
  serverInstructions,
  writePrecision,
} from "./protocol.ts";
const config = { url: "https://test.supabase.co", key: "test-public" };
const call = (body: unknown, token: boolean | string = true) =>
  new Request("https://test.supabase.co/functions/v1/menus-mcp", {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      ...(token
        ? {
          Authorization: `Bearer ${
            typeof token === "string" ? token : "test-token"
          }`,
        }
        : {}),
    },
    body: JSON.stringify(body),
  });
Deno.test("MCP sans jeton : challenge OAuth avec URL des métadonnées", async () => {
  const r = await handleMcp(
    call({ jsonrpc: "2.0", id: 1, method: "initialize" }, false),
    config,
  );
  assertEquals(r.status, 401);
  assertMatch(r.headers.get("WWW-Authenticate")!, /oauth-protected-resource/);
});
Deno.test("Métadonnées : aucune authentification ni donnée utilisateur requise", async () => {
  const r = await handleMcp(
    new Request(
      "https://test.supabase.co/functions/v1/menus-mcp/.well-known/oauth-protected-resource",
    ),
    config,
  );
  const data = await r.json();
  assertEquals(
    data.resource,
    "https://test.supabase.co/functions/v1/menus-mcp",
  );
  assertEquals(data.authorization_servers, [config.url + "/auth/v1"]);
});
Deno.test("JWT refusé par la base : aucune liste d’outils ni initialisation", async () => {
  const r = await handleMcp(
    call({ jsonrpc: "2.0", id: 1, method: "tools/list" }),
    config,
    () =>
      Promise.resolve(Response.json({ message: "denied" }, { status: 403 })),
  );
  assertEquals(r.status, 403);
});
Deno.test("CRUD : paramètres transmis sans clé privilégiée et erreur métier conservée", async () => {
  const seen: string[] = [];
  const http: typeof fetch = (_input, init) => {
    const args = JSON.parse(String(init?.body));
    seen.push(args.p_action);
    assertEquals(
      new Headers(init?.headers).get("Authorization"),
      "Bearer test-token",
    );
    return Promise.resolve(
      args.p_action === "calendars_list"
        ? Response.json({ calendars: [] })
        : Response.json({ message: "revision_conflict", code: "40001" }, {
          status: 409,
        }),
    );
  };
  const r = await handleMcp(
    call({
      jsonrpc: "2.0",
      id: 3,
      method: "tools/call",
      params: {
        name: "calendar_entry_delete",
        arguments: {
          calendar_id: "id",
          id: "entry",
          request_id: "req",
          expected_revision: 1,
        },
      },
    }),
    config,
    http,
  );
  const data = await r.json();
  assertEquals(data.result.isError, true);
  assertEquals(
    JSON.parse(data.result.content[0].text).error,
    "revision_conflict",
  );
  assertEquals(seen, ["calendars_list", "entry_delete"]);
});
// #235, #320 : lecture des favoris sans argument ni autorisation à part.
Deno.test("Favoris : action favorites_list, résumé transmis à l'agent", async () => {
  const seen: { action: string; args: unknown }[] = [];
  const http: typeof fetch = (_input, init) => {
    const body = JSON.parse(String(init?.body));
    seen.push({ action: body.p_action, args: body.p_args });
    return Promise.resolve(
      body.p_action === "calendars_list"
        ? Response.json({ calendars: [] })
        : Response.json({ favorites: [{ id: "f1", name: "Raclette" }] }),
    );
  };
  const r = await handleMcp(
    call({
      jsonrpc: "2.0",
      id: 4,
      method: "tools/call",
      params: { name: "recipe_favorites_list", arguments: {} },
    }),
    config,
    http,
  );
  const data = await r.json();
  assertEquals(
    JSON.parse(data.result.content[0].text).favorites[0].name,
    "Raclette",
  );
  assertEquals(seen, [
    { action: "calendars_list", args: {} },
    { action: "favorites_list", args: {} },
  ]);
});
Deno.test("Argument inconnu : pas d’écriture envoyée à la base", async () => {
  let calls = 0;
  const r = await handleMcp(
    call({
      jsonrpc: "2.0",
      id: 1,
      method: "tools/call",
      params: {
        name: "calendar_entry_get",
        arguments: { calendar_id: "x", id: "y", extra: true },
      },
    }),
    config,
    () => {
      calls++;
      return Promise.resolve(Response.json({ calendars: [] }));
    },
  );
  const { error } = await r.json();
  assertEquals(error.code, -32602);
  assertEquals(error.message, "Unknown argument: extra.");
  assertEquals(calls, 1);
});
Deno.test("Argument manquant ou inconnu : nommé dans l’erreur, noms inconnus bornés (#400)", async () => {
  const message = async (args: Record<string, unknown>) => {
    const r = await handleMcp(
      call({
        jsonrpc: "2.0",
        id: 1,
        method: "tools/call",
        params: { name: "calendar_entry_get", arguments: args },
      }),
      config,
      () => Promise.resolve(Response.json({ calendars: [] })),
    );
    return (await r.json()).error.message;
  };
  assertEquals(await message({}), "Missing argument: calendar_id, id.");
  assertEquals(
    await message({ calendar_id: "x", toString: 1 }),
    "Missing argument: id. Unknown argument: toString.",
  );
  const many = Object.fromEntries(
    Array.from({ length: 9 }, (_, i) => [`${i}`.padStart(100, "k"), i]),
  );
  const bounded = await message({ calendar_id: "x", id: "y", ...many });
  assertEquals(bounded.split(", ").length, 5);
  assert(bounded.length < 400);
});
// #180 : consignes de précision et avertissements transmis à l'agent.
const allowAll: typeof fetch = (_input, init) => {
  const args = JSON.parse(String(init?.body));
  return Promise.resolve(Response.json(
    args.p_action === "calendars_list" ? { calendars: [] } : {},
  ));
};
Deno.test("Initialisation : consignes de précision des ingrédients et des étapes", async () => {
  const r = await handleMcp(
    call({ jsonrpc: "2.0", id: 1, method: "initialize" }),
    config,
    allowAll,
  );
  const { instructions } = (await r.json()).result;
  assertEquals(instructions, serverInstructions);
  for (
    const part of [
      "« bœuf haché 5 % MG »",
      "« oignon jaune », pas « oignon émincé »",
      "pas « sel et poivre »",
      "relisez la période avec calendar_entries_list",
      "une action par étape",
      "le signe que c'est prêt",
      "Pas de quantité en chiffres",
      "si la réponse contient des warnings, corrigez la recette avec calendar_entry_update",
      "prepTime (travail actif",
      "« PT0M » sans cuisson",
      "totalTime, le temps avant de passer à table",
      "repos, marinade, levée",
      "warning time_missing",
      "Assaisonnement : une recette salée dit, dans l'étape concernée, quand saler et poivrer",
      "« une pincée de sel par personne », « tout le cumin », « la moitié du sel »",
      "« saler l'eau de cuisson avec tout le gros sel »",
      "« gros sel » 10 GRM",
      "Même chose pour les épices, les herbes et l'eau de cuisson",
      "« sel » et « poivre » séparés, pour une portion, avec une unité admise",
      "aucun assaisonnement listé ne manque dans les étapes",
      "saler moins, goûter avant de rectifier, ou ne pas saler ; le poivre reste indiqué dans tous les cas",
      // Retours d'usage (#180) : geste simple, attente parallèle, avertissement qui ne s'applique pas.
      "Un geste simple de préparation peut rester court, sans durée ni signe : « Peler et hacher l'ail. »",
      "quand une attente allonge vraiment la recette",
      "Une attente pendant une autre étape (5 min de repos pendant une cuisson) est déjà comptée",
      "n'allongez ni une durée ni une étape juste pour le faire disparaître",
      // Parts : source reprise, inconnues laissées à null.
      "source pour 4 avec 500 g de riz basmati → servings 4, « riz basmati » 125 GRM",
      "gardez recipeYield à 1 portion",
      "laissez servings à null, sans deviner ni mettre 1",
      "l'app affiche « Parts à préciser » et les quantités pour une personne, mais les courses de la période ne peuvent pas être générées",
    ]
  ) assertStringIncludes(instructions, part);
});
Deno.test("Outils d'écriture et champs du schéma : consignes de précision", async () => {
  const r = await handleMcp(
    call({ jsonrpc: "2.0", id: 2, method: "tools/list" }),
    config,
    allowAll,
  );
  const tools = (await r.json()).result.tools as {
    name: string;
    description: string;
    inputSchema: {
      properties: Record<string, typeof recipeSchema> & {
        servings: { type: string[]; description: string };
      };
    };
  }[];
  for (const name of ["calendar_entry_create", "calendar_entry_update"]) {
    const tool = tools.find((t) => t.name === name)!;
    assert(tool.description.endsWith(writePrecision), name);
    const recipe = tool.inputSchema.properties.recipe.properties;
    assertMatch(
      recipe.recipeIngredient.items.properties.name.description,
      /^Produit tel qu'acheté.*Pas « bœuf », « poulet », « tomates »/,
    );
    assertMatch(recipe.recipeInstructions.description, /une action chacune/);
    // Temps (#225) : décrits et contraints, mais hors de `required` (un temps absent n'est qu'un warning).
    for (const key of ["prepTime", "cookTime", "totalTime"] as const) {
      assertEquals(recipe[key].pattern, "^PT([0-9]+H)?([0-9]+M)?$", key);
      assertMatch(recipe[key].description, /^Attendu\. /, key);
    }
    assertMatch(
      recipe.cookTime.description,
      /« PT0M » pour un plat sans cuisson/,
    );
    assertMatch(
      recipe.totalTime.description,
      /avant de passer à table.*marinade/,
    );
    assertEquals(
      ["prepTime", "cookTime", "totalTime"].some((key) =>
        recipeSchema.required.includes(key)
      ),
      false,
    );
    assertMatch(
      recipe.recipeInstructions.items.properties.text.description,
      /signe que c'est prêt.*Pas « Faire cuire »/,
    );
    // Assaisonnement (#180) : rappelé au champ des étapes et à celui des ingrédients.
    assertMatch(
      recipe.recipeInstructions.items.properties.text.description,
      /quand saler et poivrer.*« une pincée de sel par personne ».*ne pas saler, mais poivrer quand même.*eau de cuisson/,
    );
    assertMatch(
      recipe.recipeIngredient.items.properties.name.description,
      /« sel », « poivre » et chaque épice : une ligne chacun/,
    );
    assertMatch(writePrecision, /l'assaisonnement/);
    // Retours d'usage (#180) : geste simple, attente parallèle, parts inconnues ou reprises d'une source.
    assertMatch(
      recipe.recipeInstructions.items.properties.text.description,
      /geste simple de préparation peut rester court/,
    );
    assertMatch(
      recipe.totalTime.description,
      /qui allongent la recette, pas celles qui se déroulent pendant une autre étape/,
    );
    const { servings } = tool.inputSchema.properties;
    assertEquals(servings.type, ["number", "null"]);
    assertMatch(
      servings.description,
      /recipeYield, « pour 4 personnes » → 4.*null si aucun des deux.*« Parts à préciser ».*absent garde la valeur et null l'efface/,
    );
    assertMatch(
      recipe.recipeYield.description,
      /^Toujours 1 portion.*servings, sauf si l'utilisateur a donné un nombre de parts : le sien prime/,
    );
  }
  for (const name of ["calendar_entry_get", "calendar_entry_delete"]) {
    assertEquals(
      tools.find((t) => t.name === name)!.description.includes(writePrecision),
      false,
    );
  }
});
Deno.test("Écriture : warnings transmis tels quels, en contenu structuré et en texte", async () => {
  const warnings = [{
    code: "ingredient_generic",
    path: "recipeIngredient[0].name",
    message: "« bœuf » est trop générique pour la liste de courses",
  }];
  const result = { calendar_id: "c", entry: { id: "e" }, warnings };
  const r = await handleMcp(
    call({
      jsonrpc: "2.0",
      id: 4,
      method: "tools/call",
      params: {
        name: "calendar_entry_create",
        arguments: {
          calendar_id: "c",
          request_id: "r",
          date: "2027-01-04",
          recipe: {},
        },
      },
    }),
    config,
    (_input, init) =>
      Promise.resolve(Response.json(
        JSON.parse(String(init?.body)).p_action === "calendars_list"
          ? { calendars: [] }
          : result,
      )),
  );
  const data = (await r.json()).result;
  assertEquals(data.isError, undefined);
  assertEquals(data.structuredContent.warnings, warnings);
  assertEquals(JSON.parse(data.content[0].text).warnings, warnings);
});
Deno.test("Recette refusée : le champ fautif arrive à l'agent", async () => {
  const r = await handleMcp(
    call({
      jsonrpc: "2.0",
      id: 5,
      method: "tools/call",
      params: {
        name: "calendar_entry_create",
        arguments: {
          calendar_id: "c",
          request_id: "r",
          date: "2027-01-04",
          recipe: {},
        },
      },
    }),
    config,
    (_input, init) =>
      Promise.resolve(
        JSON.parse(String(init?.body)).p_action === "calendars_list"
          ? Response.json({ calendars: [] })
          : Response.json({
            message: "invalid_recipe: recipeIngredient[3].unitCode",
            code: "23514",
          }, { status: 400 }),
      ),
  );
  const data = (await r.json()).result;
  assertEquals(data.isError, true);
  assertEquals(
    JSON.parse(data.content[0].text).error,
    "invalid_recipe: recipeIngredient[3].unitCode",
  );
});
// #158, lot 1 : titres et annotations attendus par les clients et les annuaires de connecteurs.
Deno.test("Outils : titre et annotations déclarés pour chacun", async () => {
  const r = await handleMcp(
    call({ jsonrpc: "2.0", id: 3, method: "tools/list" }),
    config,
    allowAll,
  );
  const tools = (await r.json()).result.tools as {
    name: string;
    title: string;
    annotations: Record<string, unknown>;
  }[];
  const expected: [string, string, boolean, boolean][] = [
    ["calendars_list", "Lister les calendriers", true, false],
    ["calendar_entries_list", "Lire les menus d'une période", true, false],
    ["recipe_favorites_list", "Lire mes favoris", true, false],
    ["recipe_favorite_get", "Lire un favori", true, false],
    ["calendar_entry_get", "Lire une recette", true, false],
    ["calendar_entry_create", "Ajouter un plat", false, false],
    ["calendar_entry_update", "Modifier un plat", false, true],
    ["calendar_entry_delete", "Supprimer un plat", false, true],
    ["image_upload_create", "Préparer un envoi", false, false],
    ["image_upload_complete", "Valider une photo", false, false],
  ];
  assertEquals(tools.map((t) => t.name), expected.map(([name]) => name));
  for (const [name, title, readOnly, destructive] of expected) {
    const tool = tools.find((t) => t.name === name)!;
    assertEquals(tool.title, title, name);
    assertEquals(tool.annotations, {
      title,
      readOnlyHint: readOnly,
      destructiveHint: destructive,
      idempotentHint: true,
      openWorldHint: name === "calendar_entry_create" ||
        name === "calendar_entry_update",
    }, name);
  }
});
Deno.test("Initialisation : serveur nommé Parcourses", async () => {
  const r = await handleMcp(
    call({ jsonrpc: "2.0", id: 4, method: "initialize" }),
    config,
    allowAll,
  );
  assertEquals((await r.json()).result.serverInfo, {
    name: "parcourses-menus",
    title: "Parcourses",
    version: "1.1.0",
  });
});

// Relecture #288 (P0) : une écriture sans image garde le chemin RPC historique, sans menu-images.
const plainRecipe = {
  "@context": "https://schema.org",
  "@type": "Recipe",
  name: "Salade",
  recipeYield: { "@type": "QuantitativeValue", value: 1, unitText: "portion" },
  recipeIngredient: [{
    "@type": "PropertyValue",
    name: "xyzzy",
    value: 1,
    unitCode: "C62",
  }],
  recipeInstructions: [{ "@type": "HowToStep", text: "Servir le xyzzy." }],
};
const writeCall = (recipe: unknown) =>
  call({
    jsonrpc: "2.0",
    id: 9,
    method: "tools/call",
    params: {
      name: "calendar_entry_create",
      arguments: {
        calendar_id: "c",
        request_id: "r",
        date: "2026-12-19",
        recipe,
      },
    },
  });
Deno.test("Recette sans image : menus_execute direct, aucun rappel de photo (#405)", async () => {
  const urls: string[] = [];
  const http: typeof fetch = (input, init) => {
    urls.push(String(input));
    const args = JSON.parse(String(init?.body));
    return Promise.resolve(Response.json(
      args.p_action === "calendars_list"
        ? { calendars: [] }
        : { id: "e", warnings: [{ code: "time_missing" }] },
    ));
  };
  const r = await handleMcp(writeCall(plainRecipe), config, http);
  const data = await r.json();
  assertEquals(
    urls.every((u) => u.endsWith("/rest/v1/rpc/menus_execute")),
    true,
  );
  const codes = data.result.structuredContent.warnings.map((
    w: { code: string },
  ) => w.code);
  assertEquals(codes, ["time_missing"]);
});
Deno.test("Consignes : photo facultative, jamais cherchée d'office, outils et champs gardés (#405)", async () => {
  const photos = serverInstructions.split("\n\n").find((p) =>
    p.startsWith("Photos :")
  )!;
  for (
    const expected of [
      "facultatives",
      "N'en cherchez pas",
      "Si l'utilisateur en veut une",
      "licence libre",
      "jamais inventée",
      "image_upload_create",
      "image_upload_complete",
      "gardez les photos",
    ]
  ) assert(photos.includes(expected), expected);
  const r = await handleMcp(
    call({ jsonrpc: "2.0", id: 1, method: "tools/list" }),
    config,
    allowAll,
  );
  const { result } = await r.json();
  const names = result.tools.map((t: { name: string }) => t.name);
  assert(names.includes("image_upload_create"));
  assert(names.includes("image_upload_complete"));
  const sent = serverInstructions + JSON.stringify(result);
  for (
    const banned of [
      "trouvée par recherche",
      "image_missing",
      "à chaque recette une photo",
      "Cherchez une adresse",
      "essayez une autre source",
    ]
  ) {
    assertEquals(sent.includes(banned), false, banned);
  }
  const { properties } = recipeSchema;
  for (
    const { image } of [
      properties,
      properties.recipeIngredient.items.properties,
      properties.recipeInstructions.items.properties,
    ]
  ) {
    assert(image.description.includes("facultative"));
    assertEquals(image.oneOf, [{ required: ["contentUrl"] }, {
      required: ["identifier"],
    }]);
  }
});
Deno.test("Recette illustrée : menu-images, code métier de la base conservé", async () => {
  const urls: string[] = [];
  const http: typeof fetch = (input, init) => {
    urls.push(String(input));
    const args = JSON.parse(String(init?.body));
    return Promise.resolve(Response.json(
      String(input).endsWith("/menu-images")
        ? { error: "entry_not_found", code: "P0002" }
        : args.p_action === "calendars_list"
        ? { calendars: [] }
        : {},
    ));
  };
  const r = await handleMcp(
    writeCall({
      ...plainRecipe,
      image: {
        "@type": "ImageObject",
        contentUrl: "https://example.org/a.jpg",
      },
    }),
    config,
    http,
  );
  const data = await r.json();
  assertEquals(urls.at(-1), config.url + "/functions/v1/menu-images");
  assertEquals(data.result.isError, true);
  assertEquals(JSON.parse(data.result.content[0].text), {
    error: "entry_not_found",
    code: "P0002",
  });
});

Deno.test("Jeton personnel : RPC anonyme, secret transmis dans le corps", async () => {
  const token = "pcs_" + "a".repeat(43);
  const actions: string[] = [];
  const response = await handleMcp(
    call({
      jsonrpc: "2.0",
      id: 1,
      method: "tools/call",
      params: {
        name: "calendar_entry_get",
        arguments: { calendar_id: "cal", id: "entry" },
      },
    }, token),
    config,
    (input, init) => {
      assertEquals(input, config.url + "/rest/v1/rpc/menus_token_execute");
      const headers = new Headers(init?.headers);
      assertEquals(headers.get("Authorization"), null);
      assertEquals(headers.get("apikey"), config.key);
      const args = JSON.parse(String(init?.body));
      assertEquals(args.p_token, token);
      actions.push(args.p_action);
      return Promise.resolve(Response.json({}));
    },
  );
  assertEquals(response.status, 200);
  assertEquals(actions, ["calendars_list", "entry_get"]);
  assert(!(await response.text()).includes(token));
});
Deno.test("Jeton personnel refusé : challenge Bearer sans découverte OAuth", async () => {
  const response = await handleMcp(
    call({ jsonrpc: "2.0", id: 1, method: "initialize" }, "pcs_invalid"),
    config,
    () =>
      Promise.resolve(
        Response.json({ message: "invalid_token" }, { status: 401 }),
      ),
  );
  assertEquals(response.status, 401);
  assertEquals(
    response.headers.get("WWW-Authenticate"),
    'Bearer error="invalid_token"',
  );
  assertEquals(await response.json(), { error: "invalid_token" });
});
