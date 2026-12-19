import { download, limit } from "./download.ts";
import { encode } from "./codec.ts";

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
async function rpc(name: string, args: unknown, token = bearer) {
  const res = await fetch(base + "/rest/v1/rpc/" + name, {
    method: "POST",
    headers: {
      apikey: key,
      Authorization: token,
      "Content-Type": "application/json",
    },
    body: JSON.stringify(args),
  });
  const data = await res.json();
  if (!res.ok) {
    throw new Error(
      res.status === 401 || res.status === 403 ? "access_denied" : data.message,
    );
  }
  return data;
}
const service = (op: string, p: unknown) =>
  rpc("menu_image_service", { op, p });
async function object(
  path: string,
  method: string,
  body?: BodyInit,
  type = "application/json",
) {
  const res = await fetch(base + "/storage/v1/object/" + path, {
    method,
    headers: { apikey: key, Authorization: bearer, "Content-Type": type },
    body,
  });
  if (!res.ok) {
    const err = await res.json();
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
  const f = await service("claim", { upload_id: id });
  if (
    req.headers.get("content-type") !== f.mime ||
    Number(req.headers.get("content-length")) !== f.bytes
  ) return new Response(null, { status: 400 });
  const bytes = await req.arrayBuffer();
  if (bytes.byteLength !== f.bytes) return new Response(null, { status: 400 });
  await object(incoming + "/" + f.uid + "/" + f.id, "POST", bytes, f.mime);
  return new Response(null, { status: 201 });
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
function failure(e: unknown) {
  const code = e instanceof Error ? e.message : "";
  if (
    /^(invalid_recipe: |access_denied$|invalid_arguments$|revision_conflict$|invalid_servings$|invalid_date$)/
      .test(code)
  ) return code;
  return /^(upload_missing|upload_expired|image_limit_reached|image_too_small|image_too_large|image_not_an_image|idempotency_conflict|request_in_progress|storage_failed)$/
      .test(code)
    ? code
    : "image_unreachable";
}
Deno.serve(async (req) => {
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
    const { uid, client } = await rpc(
      "menu_image_access",
      { cal: calendar_id },
      token,
    );
    const ctx = { uid, calendar_id, request_id, upload_id };
    if (typeof calendar_id !== "string") throw new Error("invalid_arguments");
    if (action === "import" && typeof contentUrl === "string" && contentUrl) {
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
          (ids) => service("resolve", { ...ctx, ids }),
        );
        if (!prepared) {
          await service("prepared", { ...ctx, prepared: { recipe, warnings } });
        }
        result = await rpc("menus_execute", {
          p_action: action,
          p_args: { ...args.args, calendar_id, request_id, recipe },
        }, token);
        result.warnings = [...(result.warnings ?? []), ...warnings];
      }
    } catch (e) {
      result = { error: failure(e) };
    }
    await service("finish", { ...ctx, result });
    if (action === "image_upload_complete" && !result.error) {
      await remove(incoming, [uid + "/" + upload_id]).catch(
        () => {/* Le balayage reprend les échecs. */},
      );
    }
    return Response.json(result);
  } catch (e) {
    return Response.json({ error: failure(e) }, { status: 400 });
  }
});
