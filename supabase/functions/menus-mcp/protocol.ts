import { hasImage, prepare } from "../menu-images/prepare.ts";

export interface Config {
  url: string;
  key: string;
}
const uuid = { type: "string", format: "uuid" };
const date = { type: "string", format: "date" };
const servings = {
  type: ["number", "null"],
  exclusiveMinimum: 0,
  maximum: 1000,
  multipleOf: 0.001,
  description:
    "Nombre de parts de ce repas, distinct de la recette (toujours pour une personne). Dans l'ordre : le nombre dit par l'utilisateur ; sinon celui de la source (son recipeYield, « pour 4 personnes » → 4). null si aucun des deux n'est connu : ne devinez pas, ne mettez pas 1 par défaut. Avec null, l'app affiche « Parts à préciser » et les quantités pour une personne, et les courses de la période ne peuvent pas être générées. À la création, absent vaut null ; à la modification, absent garde la valeur et null l'efface.",
};
// Consignes de précision (#180) : lues par l'agent à l'initialisation, dans la description des
// outils d'écriture, puis dans celle des champs au moment où il les remplit. Les avertissements
// renvoyés sous `warnings` viennent de menus.recipe_warnings, en base.
export const serverInstructions = [
  "Parcourses planifie des repas et en tire une liste de courses.",
  "Calendriers autorisés (#237) : calendars_list ne rend que ceux que l'utilisateur a choisi de partager. Pour en ajouter ou en retirer un, si la connexion passe par OAuth, l'utilisateur reconnecte Parcourses depuis les réglages de son agent, puis choisit ses calendriers sur la page qui s'ouvre. Vous ne pouvez pas changer ces accès vous-même.",
  "Favoris (#235) : avant de proposer une recette ou un menu, appelez recipe_favorites_list (un résumé par favori), puis recipe_favorite_get pour la recette complète de ceux que vous retenez. Privilégiez les favoris compatibles avec tous les critères demandés (allergies, exclusions, durée, saison). Les critères de la demande priment toujours : si aucun favori ne convient, proposez d'autres recettes. Pour planifier un favori, passez sa recette telle quelle à calendar_entry_create, photos comprises, et ses parts dans servings sauf demande contraire. Un favori est privé : si le calendrier visé a shared à true dans calendars_list, demandez d'abord l'accord de l'utilisateur.",
  "Recettes : composez-les pour une personne ; les parts se règlent dans l'entrée, avec servings. Ne confondez pas les unités. Écrivez dans la langue de l'utilisateur.",
  "Parts : servings est le nombre de parts du repas. Prenez le nombre dit par l'utilisateur ; sinon, si la recette vient d'une source qui l'indique (recipeYield, « pour 4 personnes »), reprenez-le dans servings. Dans les deux cas, divisez les quantités de la source par le nombre de parts de la source, et gardez recipeYield à 1 portion : source pour 4 avec 500 g de riz basmati → servings 4, « riz basmati » 125 GRM. Pour une fourchette (« 4 à 6 »), prenez le plus petit nombre et dites-le. Un rendement qui ne compte pas des personnes (« 1 gâteau », « 24 biscuits ») n'est pas un nombre de parts. Si rien ne donne le nombre de parts, laissez servings à null, sans deviner ni mettre 1 : l'app affiche « Parts à préciser » et les quantités pour une personne, mais les courses de la période ne peuvent pas être générées. Dites-le à l'utilisateur, demandez-lui le nombre, puis renseignez servings avec calendar_entry_update.",
  "Ingrédients : la liste de courses reprend chaque nom tel quel, et on la lit en magasin sans la recette. Nommez le produit tel qu'on l'achète : espèce, morceau ou coupe, forme, variété, conditionnement. Bon : « bœuf haché 5 % MG », « blanc de poulet », « tomates concassées en conserve », « crème fraîche épaisse », « riz basmati », « parmesan râpé ». Mauvais : « bœuf », « poulet », « tomates », « crème », « fromage », « riz ». La préparation (émincé, en dés, fondu) va dans les étapes, pas dans le nom : « oignon jaune », pas « oignon émincé ». Un produit par ligne : pas « sel et poivre », pas « beurre ou huile ». Même produit, même nom d'une recette à l'autre : relisez la période avec calendar_entries_list avant d'écrire.",
  "Étapes : une action par étape, dans l'ordre, que l'on suit devant les fourneaux sans autre source. Chaque étape dit quels ingrédients (avec leur nom de la liste), la taille de coupe, l'ustensile, le mode et l'intensité de cuisson (feu vif, four 180 °C chaleur tournante), la durée et le signe que c'est prêt. Pas de quantité en chiffres dans le texte, elle serait fausse une fois les parts appliquées : écrivez « tout le beurre », « la moitié du lait ». Mauvais : « Couper les ingrédients. », « Faire cuire. » Bon : « Faire dorer le bœuf haché dans une sauteuse à feu vif, 5 à 6 min, en l'émiettant à la spatule, jusqu'à ce qu'il n'y ait plus de rose. » Un geste simple de préparation peut rester court, sans durée ni signe : « Peler et hacher l'ail. »",
  "Assaisonnement : une recette salée dit, dans l'étape concernée, quand saler et poivrer, avec un repère qui reste juste quel que soit le nombre de parts : « une pincée de sel par personne », « tout le cumin », « la moitié du sel », « goûter, puis rectifier ». Même chose pour les épices, les herbes et l'eau de cuisson : « saler l'eau de cuisson avec tout le gros sel ». Tout sel, poivre ou épice employé dans une étape figure aussi dans les ingrédients, un par ligne (« sel » et « poivre » séparés, pour une portion, avec une unité admise : « sel » 1 GRM, « poivre » 0,5 GRM, « gros sel » 10 GRM, « cumin en poudre » 1 GRM) ; inversement, aucun assaisonnement listé ne manque dans les étapes. Si un ingrédient apporte déjà du sel (lardons, parmesan, bouillon cube, sauce soja), l'étape le dit et précise quoi faire : saler moins, goûter avant de rectifier, ou ne pas saler ; le poivre reste indiqué dans tous les cas. Mauvais : « Faire suer l'oignon jaune. » (sel oublié). Bon : « Faire suer l'oignon jaune dans le beurre à feu moyen avec une pincée de sel par personne, 5 min, jusqu'à ce qu'il soit translucide. »",
  "Temps (#225) : chaque recette donne prepTime (travail actif : éplucher, couper, assembler), cookTime (au feu ou au four ; « PT0M » sans cuisson) et totalTime, le temps avant de passer à table : préparation + cuisson + attentes (repos, marinade, levée, refroidissement, mise au frais). En durée ISO 8601, heures et minutes entières : « PT20M », « PT1H5M ». totalTime n'est jamais inférieur à prepTime + cookTime ; il le dépasse quand une attente allonge vraiment la recette. Une attente pendant une autre étape (5 min de repos pendant une cuisson) est déjà comptée : ne l'ajoutez pas. Un temps absent laisse la recette enregistrée avec un warning time_missing ; une forme invalide ou un total trop court est refusé.",
  "Photos : donnez à chaque recette une photo du plat et une légende. Cherchez une adresse HTTPS directe, de préférence sous licence libre, jamais inventée. Pour un fichier local ou généré, utilisez image_upload_create, PUT du fichier sur upload_url avec le Content-Type annoncé, puis image_upload_complete et mettez son identifier dans image.identifier. Parcourses conserve la photo en privé. Ajoutez une photo de produit uniquement après ingredient_image_missing. En cas de refus, essayez une autre source via calendar_entry_update.",
  "Après une écriture, si la réponse contient des warnings, corrigez la recette avec calendar_entry_update, ou dites à l'utilisateur pourquoi vous la gardez. Un warning peut ne pas s'appliquer : n'allongez ni une durée ni une étape juste pour le faire disparaître. Les achats sont générés depuis l'app.",
].join("\n\n");
export const writePrecision =
  "Suivre les consignes de précision du serveur pour les ingrédients, les étapes, l'assaisonnement et les temps. La réponse peut contenir des warnings, à corriger s'ils s'appliquent.";
const ingredientNameDescription =
  "Produit tel qu'acheté, lisible seul dans la liste de courses : espèce + morceau, forme, variété ou conditionnement. Ex. « bœuf haché 5 % MG », « blanc de poulet », « tomates concassées en conserve ». Pas « bœuf », « poulet », « tomates ». Ni préparation, ni quantité. « sel », « poivre » et chaque épice : une ligne chacun, dès qu'une étape les emploie.";
const stepTextDescription =
  "Renseignez ingredientRefs et timeRequired quand ils s’appliquent. Une action, suivie sans autre source : ingrédients (noms de la liste, sans chiffres), coupe, ustensile, feu ou four (°C), durée, signe que c'est prêt. Ex. « Faire dorer le bœuf haché à feu vif, 5 à 6 min, jusqu'à ce qu'il n'y ait plus de rose. » Pas « Faire cuire ». Un geste simple de préparation peut rester court : « Peler et hacher l'ail. » Dites aussi quand saler et poivrer, avec un repère juste quel que soit le nombre de parts (« une pincée de sel par personne », « goûter, puis rectifier ») ; si un ingrédient est déjà salé, saler moins, goûter avant ou ne pas saler, mais poivrer quand même ; idem pour épices, herbes et eau de cuisson.";
// Durée ISO 8601 en heures et minutes entières, au plus 100 h (contrôlée par menus.recipe_minutes). Les trois temps
// sont attendus mais hors de `required` : un client qui valide le schéma refuserait la recette, alors que le serveur
// l'enregistre avec un warning time_missing (décision #225).
const duration = (description: string) => ({
  type: "string",
  pattern: "^PT([0-9]+H)?([0-9]+M)?$",
  description: `Attendu. ${description}`,
});
const image = (description: string) => ({
  type: "object",
  description,
  additionalProperties: false,
  required: ["@type"],
  oneOf: [{ required: ["contentUrl"] }, { required: ["identifier"] }],
  properties: {
    "@type": { const: "ImageObject" },
    contentUrl: {
      type: "string",
      maxLength: 2000,
      pattern: "^https://",
      description:
        "Fichier JPEG, PNG ou WebP direct, pas une page ni une miniature de moteur de recherche.",
    },
    identifier: { type: "string", pattern: "^sha256:[0-9a-f]{64}$" },
    caption: { type: "string", maxLength: 200 },
    creditText: { type: "string", maxLength: 253 },
    width: { type: "integer" },
    height: { type: "integer" },
  },
});
export const recipeSchema = {
  type: "object",
  additionalProperties: false,
  required: [
    "@context",
    "@type",
    "name",
    "recipeYield",
    "recipeIngredient",
    "recipeInstructions",
  ],
  properties: {
    "@context": { const: "https://schema.org" },
    "@type": { const: "Recipe" },
    image: image(
      "Photo du plat, adresse trouvée par recherche ou identifier obtenu par image_upload_complete. Décrivez le plat dans caption.",
    ),
    name: { type: "string", minLength: 1, maxLength: 200 },
    description: { type: "string", maxLength: 3000 },
    prepTime: duration(
      "Préparation, travail actif (éplucher, couper, assembler), au moins une minute. Ex. « PT20M ».",
    ),
    cookTime: duration(
      "Cuisson au feu ou au four. « PT0M » pour un plat sans cuisson. Ex. « PT30M ».",
    ),
    totalTime: duration(
      "Temps avant de passer à table : préparation + cuisson + attentes (repos, marinade, levée, refroidissement, mise au frais) qui allongent la recette, pas celles qui se déroulent pendant une autre étape. Jamais inférieur à prepTime + cookTime. Ex. « PT12H35M » pour une marinade d'une nuit.",
    ),
    recipeYield: {
      type: "object",
      description:
        "Toujours 1 portion : les quantités sont pour une personne. Les quantités d'une source pour 4 personnes sont divisées par 4. Son recipeYield va dans servings, sauf si l'utilisateur a donné un nombre de parts : le sien prime.",
      additionalProperties: false,
      required: ["@type", "value", "unitText"],
      properties: {
        "@type": { const: "QuantitativeValue" },
        value: { const: 1 },
        unitText: { const: "portion" },
      },
    },
    recipeIngredient: {
      type: "array",
      minItems: 1,
      maxItems: 100,
      items: {
        type: "object",
        additionalProperties: false,
        required: ["@type", "name", "value", "unitCode"],
        properties: {
          "@type": { const: "PropertyValue" },
          image: image(
            "Photo du produit à acheter si ingredient_image_missing.",
          ),
          name: {
            type: "string",
            minLength: 1,
            maxLength: 200,
            description: ingredientNameDescription,
          },
          value: {
            type: "number",
            exclusiveMinimum: 0,
            maximum: 1000000,
            multipleOf: 0.001,
          },
          unitCode: { enum: ["GRM", "KGM", "MLT", "CLT", "LTR", "C62"] },
        },
      },
    },
    recipeInstructions: {
      type: "array",
      description:
        "Étapes dans l'ordre, une action chacune ; le plus souvent 4 à 12.",
      minItems: 1,
      maxItems: 100,
      items: {
        type: "object",
        additionalProperties: false,
        required: ["@type", "text"],
        properties: {
          "@type": { const: "HowToStep" },
          image: image("Photo facultative du geste ou du résultat."),
          timeRequired: {
            ...duration(""),
            description:
              "Durée de cette étape si applicable, par exemple PT6M. Pour une plage, donnez le maximum.",
          },
          ingredientRefs: {
            type: "array",
            uniqueItems: true,
            items: { type: "integer", minimum: 0 },
            description:
              "Indices des ingrédients utilisés dans cette étape, à partir de zéro dans recipeIngredient.",
          },
          text: {
            type: "string",
            minLength: 1,
            maxLength: 3000,
            description: stepTextDescription,
          },
        },
      },
    },
  },
};
const calendar = { calendar_id: uuid };
const mutation = { ...calendar, request_id: uuid };
const tools = [
  [
    "calendars_list",
    "Lister les calendriers explicitement autorisés. shared vaut true si d'autres personnes voient le calendrier.",
    {},
    [],
    "calendars_list",
    true,
  ],
  [
    "calendar_entries_list",
    "Lire une période, dans l’ordre des plats de chaque jour.",
    { ...calendar, start_date: date, end_date: date },
    ["calendar_id", "start_date", "end_date"],
    "entries_list",
    true,
  ],
  [
    "recipe_favorites_list",
    "Lister les recettes favorites du compte, de la plus récente à la plus ancienne : id, nom, totalTime, parts, noms des ingrédients et présence d'une photo. Indépendant des calendriers, en lecture seule.",
    {},
    [],
    "favorites_list",
    true,
  ],
  [
    "recipe_favorite_get",
    "Lire la recette complète d'un favori (copie privée), ses parts et sa date d'enregistrement.",
    { id: uuid },
    ["id"],
    "favorite_get",
    true,
  ],
  [
    "calendar_entry_get",
    "Lire une recette complète, ses parts et sa révision.",
    { ...calendar, id: uuid },
    ["calendar_id", "id"],
    "entry_get",
    true,
  ],
  [
    "calendar_entry_create",
    "Ajouter un plat. Recette pour une personne ; parts (servings) : celles dites par l'utilisateur, sinon celles de la source ; null si inconnues. Utiliser une nouvelle request_id par intention et la conserver en cas de réessai. " +
    writePrecision,
    {
      ...mutation,
      date,
      position: { type: "integer", minimum: 0, maximum: 100000 },
      servings,
      recipe: recipeSchema,
    },
    ["calendar_id", "request_id", "date", "recipe"],
    "entry_create",
    false,
  ],
  [
    "calendar_entry_update",
    "Modifier un plat avec sa révision courante. Sur conflit, relire. Les champs absents restent inchangés. " +
    writePrecision,
    {
      ...mutation,
      id: uuid,
      expected_revision: { type: "integer", minimum: 1 },
      date,
      position: { type: "integer", minimum: 0, maximum: 100000 },
      servings,
      recipe: recipeSchema,
    },
    ["calendar_id", "request_id", "id", "expected_revision"],
    "entry_update",
    false,
  ],
  [
    "calendar_entry_delete",
    "Supprimer un plat après demande utilisateur, avec contrôle de révision.",
    {
      ...mutation,
      id: uuid,
      expected_revision: { type: "integer", minimum: 1 },
    },
    ["calendar_id", "request_id", "id", "expected_revision"],
    "entry_delete",
    false,
  ],
  [
    "image_upload_create",
    "Obtenir une adresse PUT à usage unique (10 min) pour une photo JPEG, PNG ou WebP de 10 Mio au plus.",
    {
      ...mutation,
      content_type: { enum: ["image/jpeg", "image/png", "image/webp"] },
      bytes: { type: "integer", minimum: 1, maximum: 10485760 },
    },
    ["calendar_id", "request_id", "content_type", "bytes"],
    "image_upload_create",
    false,
  ],
  [
    "image_upload_complete",
    "Valider la photo et obtenir son identifier ou le motif du refus.",
    {
      ...mutation,
      upload_id: uuid,
      caption: { type: "string", maxLength: 200 },
    },
    ["calendar_id", "request_id", "upload_id"],
    "image_upload_complete",
    false,
  ],
] as const;
type ToolName = (typeof tools)[number][0];
/**
 * Titre lisible et effet de chaque outil, déclarés et non déduits du nom (#158, lot 1).
 * `destructive` : l'outil remplace ou retire des données existantes (sens de la spécification MCP) ; un ajout ne l'est
 * pas. Tous les outils sont idempotents : `request_id` est dédoublonné en base (`menus.requests`) et `update` comme
 * `delete` exigent la révision courante, donc un même appel rejoué n'a aucun effet de plus.
 */
export const toolMeta: Record<
  ToolName,
  { title: string; destructive: boolean }
> = {
  image_upload_create: { title: "Préparer un envoi", destructive: false },
  image_upload_complete: { title: "Valider une photo", destructive: false },
  calendars_list: { title: "Lister les calendriers", destructive: false },
  calendar_entries_list: {
    title: "Lire les menus d'une période",
    destructive: false,
  },
  recipe_favorites_list: { title: "Lire mes favoris", destructive: false },
  recipe_favorite_get: { title: "Lire un favori", destructive: false },
  calendar_entry_get: { title: "Lire une recette", destructive: false },
  calendar_entry_create: { title: "Ajouter un plat", destructive: false },
  calendar_entry_update: { title: "Modifier un plat", destructive: true },
  calendar_entry_delete: { title: "Supprimer un plat", destructive: true },
};
export async function handleMcp(
  request: Request,
  config: Config,
  http: typeof fetch = fetch,
): Promise<Response> {
  const endpoint = new URL(config.url + "/functions/v1/menus-mcp");
  const metadata = endpoint.href + "/.well-known/oauth-protected-resource";
  const headers: Record<string, string> = {
    "Content-Type": "application/json",
    "Cache-Control": "no-store",
    "Access-Control-Allow-Origin": "https://claude.ai",
    "Access-Control-Allow-Headers":
      "authorization,content-type,mcp-protocol-version",
    "Access-Control-Expose-Headers": "WWW-Authenticate",
  };
  const json = (
    body: unknown,
    status = 200,
    extra: Record<string, string> = {},
  ) =>
    new Response(JSON.stringify(body), {
      status,
      headers: { ...headers, ...extra },
    });
  if (request.method === "OPTIONS") {
    return new Response(null, {
      status: 204,
      headers: {
        ...headers,
        "Access-Control-Allow-Methods": "POST,GET,OPTIONS",
      },
    });
  }
  if (
    new URL(request.url).pathname.includes(
      "/.well-known/oauth-protected-resource",
    )
  ) {
    return json({
      resource: endpoint.href,
      authorization_servers: [config.url + "/auth/v1"],
      resource_name: "Calendriers de menus Parcourses",
    });
  }
  if (request.method !== "POST") {
    return json({ error: "method_not_allowed" }, 405);
  }
  const origin = request.headers.get("Origin");
  if (
    origin &&
    ![
      "https://claude.ai",
      "https://www.claude.ai",
      "https://parcourses.hadrien.eu",
    ].includes(origin)
  ) {
    return json({ error: "origin_denied" }, 403);
  }
  const authorization = request.headers.get("Authorization");
  // Deux champs du challenge OAuth public : schéma HTTP puis paramètre de découverte.
  // Il ne contient aucun identifiant d’accès ni jeton embarqué.
  const challenge = {
    "WWW-Authenticate": ["Bearer", `resource_metadata="${metadata}"`].join(" "),
  };
  if (!authorization?.match(/^Bearer [^\s]+$/i)) {
    return json({ error: "authentication_required" }, 401, challenge);
  }
  const personalToken = authorization.slice(7).startsWith("pcs_");
  const invalidToken = () =>
    json({ error: "invalid_token" }, 401, {
      "WWW-Authenticate": 'Bearer error="invalid_token"',
    });
  if (Number(request.headers.get("Content-Length") ?? 0) > 160000) {
    return json({ error: "request_too_large" }, 413);
  }
  let body: Record<string, unknown>;
  try {
    const text = await request.text();
    if (new TextEncoder().encode(text).length > 160000) {
      return json({ error: "request_too_large" }, 413);
    }
    body = JSON.parse(text);
  } catch {
    return json({ error: "invalid_json" }, 400);
  }
  if (
    !body || Array.isArray(body) || body.jsonrpc !== "2.0" ||
    typeof body.method !== "string"
  ) {
    return json({
      jsonrpc: "2.0",
      id: null,
      error: { code: -32600, message: "Invalid Request" },
    }, 400);
  }
  const id = body.id ?? null;
  const error = (code: number, message: string) =>
    json({ jsonrpc: "2.0", id, error: { code, message } });
  // La vérification est faite même pour initialize/tools/list, sans faire confiance à un JWT décodé.
  const rpc = async (action: string, args: unknown) => {
    const rpcName = personalToken ? "menus_token_execute" : "menus_execute";
    const response = await http(config.url + "/rest/v1/rpc/" + rpcName, {
      method: "POST",
      headers: {
        apikey: config.key,
        ...(personalToken ? {} : { Authorization: authorization }),
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        p_action: action,
        p_args: args,
        ...(personalToken ? { p_token: authorization.slice(7) } : {}),
      }),
    });
    return { response, data: await response.json() };
  };
  try {
    const identity = await rpc("calendars_list", {});
    if (!identity.response.ok) {
      if (personalToken && identity.data.message === "invalid_token") {
        return invalidToken();
      }
      return json(
        { error: "access_denied" },
        identity.response.status === 401 ? 401 : 403,
        challenge,
      );
    }
    if (body.method.startsWith("notifications/")) {
      return new Response(null, { status: 202, headers });
    }
    if (body.method === "initialize") {
      return json({
        jsonrpc: "2.0",
        id,
        result: {
          protocolVersion: "2025-11-25",
          capabilities: { tools: {} },
          serverInfo: {
            name: "parcourses-menus",
            title: "Parcourses",
            version: "1.1.0",
          },
          instructions: serverInstructions,
        },
      });
    }
    if (body.method === "ping") return json({ jsonrpc: "2.0", id, result: {} });
    if (body.method === "tools/list") {
      return json({
        jsonrpc: "2.0",
        id,
        result: {
          tools: tools.map((
            [name, description, properties, required, , readOnly],
          ) => ({
            name,
            title: toolMeta[name].title,
            description,
            inputSchema: {
              type: "object",
              properties,
              required,
              additionalProperties: false,
            },
            annotations: {
              title: toolMeta[name].title,
              readOnlyHint: readOnly,
              destructiveHint: toolMeta[name].destructive,
              idempotentHint: true,
              openWorldHint: name === "calendar_entry_create" ||
                name === "calendar_entry_update",
            },
          })),
        },
      });
    }
    if (body.method !== "tools/call") return error(-32601, "Method not found");
    const params = body.params as {
      name?: string;
      arguments?: Record<string, unknown>;
    };
    const tool = tools.find((t) => t[0] === params?.name);
    if (!tool) return error(-32602, "Unknown tool");
    const args = params.arguments ?? {};
    if (typeof args !== "object" || Array.isArray(args)) {
      return error(-32602, "Invalid arguments");
    }
    // Nommer l'argument fautif (#400) : l'agent corrige son appel sans deviner. Noms inconnus bornés, ils viennent du client.
    const missing = tool[3].filter((key) => !(key in args));
    const unknown = Object.keys(args).filter((key) =>
      !Object.hasOwn(tool[2], key)
    );
    if (missing.length || unknown.length) {
      return error(
        -32602,
        [
          missing.length ? `Missing argument: ${missing.join(", ")}.` : "",
          unknown.length
            ? `Unknown argument: ${
              unknown.slice(0, 5).map((key) => key.slice(0, 64)).join(", ")
            }.`
            : "",
        ].filter(Boolean).join(" "),
      );
    }
    const images = async () => {
      const response = await http(config.url + "/functions/v1/menu-images", {
        method: "POST",
        headers: {
          apikey: config.key,
          Authorization: authorization,
          "Content-Type": "application/json",
        },
        body: JSON.stringify(
          tool[4].startsWith("image_") ? { ...args, action: tool[4] } : {
            action: tool[4],
            calendar_id: args.calendar_id,
            request_id: args.request_id,
            args,
          },
        ),
      });
      const data = await response.json();
      if (data.error) {
        return {
          response: new Response(null, { status: 400 }),
          data: { message: data.error, code: data.code ?? data.error },
        };
      }
      return { response, data };
    };
    const write = ["entry_create", "entry_update"].includes(tool[4]) &&
      args.recipe;
    // Seules les recettes illustrées et les outils image_* dépendent de menu-images. Une recette sans image
    // garde le chemin RPC historique ; les rappels de photo manquante sont calculés ici, sans réseau.
    const { response, data } = tool[4] === "calendars_list"
      ? identity
      : tool[4].startsWith("image_") || (write && hasImage(args.recipe))
      ? await images()
      : await rpc(tool[4], args);
    if (personalToken && !response.ok && data.message === "invalid_token") {
      return invalidToken();
    }
    if (write && response.ok && !hasImage(args.recipe) && data) {
      const { warnings } = await prepare(
        structuredClone(args.recipe) as Parameters<typeof prepare>[0],
        () => Promise.reject(new Error("no_image")),
      ).catch(() => ({ warnings: [] }));
      data.warnings = [...(data.warnings ?? []), ...warnings];
    }
    const payload = response.ok ? data : {
      error: data.message ?? "operation_failed",
      code: data.code ?? "unknown",
    };
    return json({
      jsonrpc: "2.0",
      id,
      result: {
        content: [{ type: "text", text: JSON.stringify(payload) }],
        ...(response.ok ? { structuredContent: payload } : { isError: true }),
      },
    });
  } catch {
    return error(-32603, "Service temporarily unavailable");
  }
}
