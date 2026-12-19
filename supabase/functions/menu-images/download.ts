import ipaddr from "npm:ipaddr.js@2.2.0";

export const limit = 10 * 1024 * 1024;
export function target(raw: string) {
  const url = new URL(raw);
  if (
    raw.length > 2000 || url.protocol !== "https:" || url.port ||
    url.username || url.password || !/^[a-z0-9.-]{1,253}$/.test(url.hostname) ||
    !url.hostname.includes(".") || ipaddr.isValid(url.hostname)
  ) throw new Error("image_unreachable");
  return url;
}
// IPv4 uniquement. Connexion à l'adresse contrôlée, SNI et certificat pour le nom d'origine.
export function pinned(addresses: string[]) {
  if (
    !addresses.length ||
    addresses.some((a) =>
      !ipaddr.IPv4.isValid(a) || ipaddr.IPv4.parse(a).range() !== "unicast" ||
      a === "168.63.129.16" || /^192\.(0\.0|88\.99)\./.test(a)
    )
  ) throw new Error("image_unreachable");
  return addresses[0];
}
// Le runtime Edge ignore servername dans node:https. Séparer TCP et TLS garantit
// que la connexion va à l’IP vérifiée et que le certificat couvre le nom initial.
async function get(url: URL, signal: AbortSignal) {
  const hostname = url.hostname;
  const ip = pinned(await Deno.resolveDns(hostname, "A", { signal }));
  signal.throwIfAborted();
  let socket: Deno.Conn = await Deno.connect({
    hostname: ip,
    port: 443,
    signal,
  });
  const close = () => {
    try {
      socket.close();
    } catch { /* Déjà fermé. */ }
  };
  signal.addEventListener("abort", close, { once: true });
  try {
    socket = await Deno.startTls(socket as Deno.TcpConn, { hostname });
    signal.throwIfAborted();
    let request = new TextEncoder().encode(
      "GET " + url.pathname + url.search + " HTTP/1.1\r\nHost: " + hostname +
        "\r\nUser-Agent: Parcourses-image-fetch/1.0\r\nConnection: close\r\nAccept-Encoding: identity\r\n\r\n",
    );
    while (request.length) {
      request = request.subarray(await socket.write(request));
    }
    const buffer = new Uint8Array(16384);
    let pos = 0, end = 0;
    const refill = async () => {
      if (pos < end) return true;
      pos = 0;
      end = await socket.read(buffer) ?? 0;
      return end > 0;
    };
    let overhead = 65536;
    const line = async () => {
      let text = "";
      while (await refill()) {
        if (--overhead < 0) break;
        const b = buffer[pos++];
        if (b === 10 && text.endsWith("\r")) return text.slice(0, -1);
        text += String.fromCharCode(b);
      }
      throw new Error("image_unreachable");
    };
    const status = Number((await line()).split(" ")[1]);
    const headers = new Headers();
    for (let s = await line(); s; s = await line()) {
      const i = s.indexOf(":");
      if (i <= 0) throw new Error("image_unreachable");
      headers.append(s.slice(0, i), s.slice(i + 1).trim());
    }
    const location = headers.get("location");
    if (location && [301, 302, 303, 307, 308].includes(status)) {
      return { location };
    }
    if (status !== 200) throw new Error("image_unreachable");
    const output = new Uint8Array(limit);
    let length = 0;
    const read = async (count: number) => {
      if (count > limit - length) throw new Error("image_too_large");
      while (count > 0) {
        if (!await refill()) throw new Error("image_unreachable");
        const n = Math.min(count, end - pos);
        output.set(buffer.subarray(pos, pos + n), length);
        count -= n;
        pos += n;
        length += n;
      }
    };
    if (headers.get("transfer-encoding")?.toLowerCase() === "chunked") {
      while (true) {
        const value = (await line()).split(";")[0];
        if (!/^[a-f0-9]+$/i.test(value)) throw new Error("image_unreachable");
        const size = parseInt(value, 16);
        if (!size) break;
        await read(size);
        if (await line() !== "") throw new Error("image_unreachable");
      }
    } else if (headers.has("content-length")) {
      await read(Number(headers.get("content-length")));
    } else while (await refill()) await read(end - pos);
    return { bytes: output.subarray(0, length), creditText: hostname };
  } finally {
    signal.removeEventListener("abort", close);
    close();
  }
}
export async function download(raw: string) {
  const signal = AbortSignal.timeout(8000);
  let url = target(raw);
  for (let n = 0; n <= 3; n++) {
    const response = await get(url, signal);
    if (response.bytes) return response;
    url = target(new URL(response.location!, url).href);
  }
  throw new Error("image_unreachable");
}
