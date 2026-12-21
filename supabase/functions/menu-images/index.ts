import { download, limit } from "./download.ts";
import { encode, sniff } from "./codec.ts";
import { failure } from "./errors.ts";

const base = Deno.env.get("SUPABASE_URL")!;
const key = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const endpoint = Deno.env.get("MENU_IMAGES_PUBLIC_URL") ||
  base + "/functions/v1/menu-images";
const bucket = "menu-images";
const incoming = bucket + "-incoming";
const bearer = "Bearer " + key;
const enc = new TextEncoder();
const hex = (buf: ArrayBuffer) =>
  Array.from(new Uint8Array(buf), (v) => v.toString(16).padStart(2, "0")).join(
    "",
  );
const signature = async (id: string) =>
  hex(
    await crypto.subtle.sign(
      "HMAC",
      await crypto.subtle.importKey(
        "raw",
        enc.encode(Deno.env.get("MENU_IMAGES_SECRET")!),
        { name: "HMAC", hash: "SHA-256" },
        false,
        ["sign"],
      ),
      enc.encode("put:" + id),
    ),
  );
const digest = async (bytes: Uint8Array<ArrayBuffer>) =>
  "sha256:" + hex(await crypto.subtle.digest("SHA-256", bytes));
const root = (id: string) => id.slice(7, 9) + "/" + id.slice(7);
// Une erreur 4xx de menus_execute est une erreur métier (invalid_parts, entry_not_found…) : transmise telle quelle,
// comme sur le chemin RPC historique. Une 5xx ou une réponse illisible reste transitoire.
class RpcError extends Error {
  constructor(message: string, readonly code?: string, readonly status = 0) {
    super(message);
  }
}
async function rpc(
  name: string,
  args: unknown,
  token: string | null = bearer,
) {
  const res = await fetch(base + "/rest/v1/rpc/" + name, {
    method: "POST",
    headers: {
      // Sans Authorization, la clé publique donne le rôle anon.
      apikey: token === null ? Deno.env.get("SUPABASE_ANON_KEY")! : key,
      ...(token === null ? {} : { Authorization: token }),
      "Content-Type": "application/json",
    },
    body: JSON.stringify(args),
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    throw new RpcError(
      res.status === 401 || res.status === 403
        ? "access_denied"
        : res.status < 500 && typeof data.message === "string"
        ? data.message
        : "temporarily_unavailable",
      data.code,
      res.status,
    );
  }
  return data;
}
// Jeton personnel (« pcs_… », #158) : PostgREST ne le lit pas. Il passe par la RPC anonyme, dans le corps.
const asUser = (token: string, action: string, args: unknown) =>
  token.startsWith("Bearer pcs_")
    ? rpc(
      "menus_token_execute",
      { p_token: token.slice(7), p_action: action, p_args: args },
      null,
    )
    : action === "image_access"
    ? rpc("menu_image_access", {
      cal: (args as { calendar_id: unknown }).calendar_id,
    }, token)
    : rpc("menus_execute", { p_action: action, p_args: args }, token);
const service = (op: string, p: unknown) =>
  rpc("menu_image_service", { op, p });
async function object(
  path: string,
  method: string,
  body?: BodyInit,
  type = "application/json",
  upsert = false,
) {
  const res = await fetch(base + "/storage/v1/object/" + path, {
    method,
    headers: {
      apikey: key,
      Authorization: bearer,
      "Content-Type": type,
      ...(upsert ? { "x-upsert": "true" } : {}),
    },
    body,
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({}));
    if (
      method === "POST" && type === "image/webp" &&
      String(err.statusCode) === "409"
    ) return res;
    throw new Error(method === "GET" ? "upload_missing" : "storage_failed");
  }
  if (method !== "GET") await res.body?.cancel();
  return res;
}
async function remove(name: string, prefixes: string[]) {
  if (prefixes.length) {
    await object(name, "DELETE", JSON.stringify({ prefixes }));
  }
}
async function sweep() {
  const { files, images } = await service("sweep", {});
  await remove(incoming, files);
  for (const identifier of images) {
    if (await service("remove", { identifier })) {
      await remove(
        bucket,
        ["thumb", "full"].map((v) => root(identifier) + "/" + v + ".webp"),
      );
      await service("removed", { identifier });
    }
  }
}
async function put(req: Request, url: URL) {
  const id = url.searchParams.get("id")!;
  if (!id || url.searchParams.get("sig") !== await signature(id)) {
    return new Response(null, { status: 403 });
  }
  // Réservation temporaire du lien : il n'est consommé (used) qu'après une réception valide et stockée.
  // Un envoi refusé ou interrompu libère la réservation, le même lien reste utilisable jusqu'à son expiration.
  const status = (e: unknown) => {
    const code = e instanceof Error ? e.message : "";
    return code === "request_in_progress"
      ? 409
      : code === "upload_expired"
      ? 410
      : 503;
  };
  let f;
  try {
    f = await service("claim", { upload_id: id });
  } catch (e) {
    return new Response(null, { status: status(e) });
  }
  const lease = { upload_id: id, lease: f.lease };
  const reject = async (code: number) => {
    await service("unclaim", lease).catch(() => {/* Expire seule. */});
    return new Response(null, { status: code });
  };
  try {
    if (
      req.headers.get("content-type") !== f.mime ||
      Number(req.headers.get("content-length")) !== f.bytes
    ) return await reject(400);
    const bytes = new Uint8Array(await req.arrayBuffer());
    if (bytes.byteLength !== f.bytes || sniff(bytes) !== f.mime) {
      return await reject(400);
    }
    await object(
      incoming + "/" + f.uid + "/" + f.id,
      "POST",
      bytes,
      f.mime,
      true,
    );
    await service("received", lease);
    return new Response(null, { status: 201 });
  } catch (e) {
    const code = status(e);
    return code === 503
      ? await reject(503)
      : new Response(null, { status: code });
  }
}
async function processImage(ctx: Record<string, string>, url?: string) {
  let bytes: Uint8Array<ArrayBuffer>, creditText: string, path = "";
  if (url) {
    await service("reserve", ctx);
    ({ bytes, creditText } = await download(url));
  } else {
    const f = await service("complete", ctx);
    path = f.uid + "/" + f.id;
    bytes = new Uint8Array(
      await (await object(incoming + "/" + path, "GET")).arrayBuffer(),
    );
    creditText = "envoyée par l’agent";
  }
  const identifier = await digest(bytes);
  const known = await service("lookup", { ...ctx, identifier });
  if (known.width) {
    const canonical = await service("attach", {
      ...ctx,
      identifier,
      ...known,
      creditText,
      bytes: bytes.length,
    });
    return { "@type": "ImageObject", identifier, ...canonical, ...known };
  }
  const { full, thumb, width, height } = await encode(bytes).catch((e) => {
    throw new Error(
      /^image_/.test(e.message) ? e.message : "image_not_an_image",
    );
  });
  const image = {
    "@type": "ImageObject",
    identifier,
    width,
    height,
    creditText,
  };
  await service("stage", { ...ctx, ...image, bytes: bytes.length });
  await Promise.all(
    Object.entries({ full, thumb }).map(([variant, data]) =>
      object(
        bucket + "/" + root(identifier) + "/" + variant + ".webp",
        "POST",
        data,
        "image/webp",
      )
    ),
  );
  const canonical = await service("attach", {
    ...ctx,
    ...image,
    bytes: bytes.length,
  });
  return { ...image, ...canonical };
}
Deno.serve(async (req) => {
  let fallback = "image_unreachable";
  try {
    const secret = Deno.env.get("MENU_IMAGES_SECRET");
    if (!secret) return new Response(null, { status: 503 });
    if (req.method === "PUT") return await put(req, new URL(req.url));
    const token = req.headers.get("Authorization");
    if (req.method !== "POST" || !token) {
      return new Response(null, { status: 403 });
    }
    if (token === "Bearer " + secret) {
      await sweep();
      return Response.json({ ok: true });
    }
    fallback = "temporarily_unavailable";
    const len = Number(req.headers.get("content-length"));
    if (!len || len > 180000) return new Response(null, { status: 413 });
    const args = await req.json();
    const {
      calendar_id,
      request_id,
      upload_id,
      action,
      content_type,
      bytes,
      contentUrl,
    } = args;
    const { uid, client } = await asUser(token, "image_access", {
      calendar_id,
    });
    const ctx = { uid, calendar_id, request_id, upload_id };
    if (typeof calendar_id !== "string") throw new Error("invalid_arguments");
    if (action === "import" && typeof contentUrl === "string" && contentUrl) {
      fallback = "image_unreachable";
      return Response.json(await processImage(ctx, contentUrl));
    }
    if (
      ![
        "image_upload_create",
        "image_upload_complete",
        "entry_create",
        "entry_update",
      ].includes(action)
    ) return new Response(null, { status: 400 });
    if (typeof request_id !== "string") throw new Error("invalid_arguments");
    const fingerprint = await digest(
      enc.encode(
        JSON.stringify(
          [client, args],
          (_, v) =>
            v && typeof v === "object" && !Array.isArray(v)
              ? Object.fromEntries(
                Object.keys(v).sort((a, b) => a.localeCompare(b, "en")).map((
                  k,
                ) => [k, v[k]]),
              )
              : v,
        ),
      ),
    );
    const { cached, prepared } = await service("begin", {
      ...ctx,
      fingerprint,
    });
    if (cached) return Response.json(cached);
    let result;
    try {
      if (action === "image_upload_create") {
        if (
          !["image/jpeg", "image/png", "image/webp"].includes(content_type) ||
          !Number.isInteger(bytes) || bytes < 1 || bytes > limit
        ) throw new Error("image_not_an_image");
        const f = await service("upload", { ...ctx, content_type, bytes });
        result = {
          ...f,
          upload_url: endpoint + "?id=" + f.upload_id + "&sig=" +
            await signature(f.upload_id),
        };
      } else if (action === "image_upload_complete") {
        result = {
          ...await processImage(ctx),
          caption: typeof args.caption === "string"
            ? args.caption.slice(0, 200)
            : undefined,
        };
      } else {
        const { prepare } = await import("./prepare.ts");
        const { recipe, warnings } = prepared ?? await prepare(
          args.args.recipe,
          async (contentUrl) => {
            const res = await fetch(base + "/functions/v1/menu-images", {
              method: "POST",
              headers: {
                Authorization: token,
                apikey: Deno.env.get("SUPABASE_ANON_KEY")!,
                "Content-Type": "application/json",
              },
              body: JSON.stringify({
                action: "import",
                calendar_id,
                contentUrl,
              }),
            });
            return await res.json();
          },
          // client (null pour l’app) : une photo de favori n’est rattachée que si l’appelant peut lire les
          // favoris (#235). Absent, rien n’est rattaché.
          (ids) => service("resolve", { ...ctx, client, ids }),
        );
        if (!prepared) {
          await service("prepared", { ...ctx, prepared: { recipe, warnings } });
        }
        result = await asUser(token, action, {
          ...args.args,
          calendar_id,
          request_id,
          recipe,
        }).catch((e) => {
          // Un conflit de sérialisation ou un interblocage reste transitoire, revision_conflict non.
          const busy = ["40001", "40P01"].includes(e?.code) &&
            e.message !== "revision_conflict";
          throw e instanceof RpcError && e.status >= 400 && e.status < 500 &&
              !busy
            ? Object.assign(e, { business: true })
            : e;
        });
        result.warnings = [...(result.warnings ?? []), ...warnings];
      }
    } catch (e) {
      result = failure(e, "temporarily_unavailable");
    }
    // Une erreur transitoire (Storage, réseau, conflit passager) n'est pas mémorisée : la même requête
    // (même request_id, mêmes arguments) peut être rejouée, en reprenant la recette déjà préparée.
    if (result.retryable) {
      await service("release", ctx).catch(() => {/* Reprise après 90 s. */});
      return Response.json(result);
    }
    await service("finish", { ...ctx, result });
    if (action === "image_upload_complete" && !result.error) {
      await remove(incoming, [uid + "/" + upload_id]).catch(
        () => {/* Le balayage reprend les échecs. */},
      );
    }
    return Response.json(result);
  } catch (e) {
    return Response.json(failure(e, fallback), { status: 400 });
  }
});
