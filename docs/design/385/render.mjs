// Rend <agent>-animation.html en site/aide/agents/<agent>.mp4 (avec la musique) et <agent>.jpg (image d'attente, ici). Node 22+, ffmpeg et chrome-headless-shell.
// MUSIC : morceau d'au moins la durée de la vidéo, jamais versé au dépôt. Coupé, ramené à -24 LUFS, fondu de sortie de 1,5 s.
// Usage : CHROME=/chemin/chrome-headless-shell MUSIC=/chemin/musique.wav node docs/design/385/render.mjs claude|chatgpt
import { spawn, execFileSync, spawnSync } from "node:child_process";
import { copyFileSync, mkdtempSync, writeFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
const here = dirname(fileURLToPath(import.meta.url)), FPS = 24;
const agent = process.argv[2];
if (!["claude", "chatgpt"].includes(agent)) throw new Error("usage : render.mjs claude|chatgpt");
const music = process.env.MUSIC;
if (!music) throw new Error("MUSIC : chemin de la musique");
const site = join(here, "../../../site/aide/agents");
const dir = mkdtempSync(join(tmpdir(), "p385-"));
const chrome = spawn(process.env.CHROME, ["--remote-debugging-port=0", "--hide-scrollbars", "--allow-file-access-from-files", `--user-data-dir=${dir}/profile`, "about:blank"]);
try {
  const port = await new Promise((ok, ko) => {
    chrome.on("error", ko);
    chrome.stderr.on("data", (d) => { const m = /127\.0\.0\.1:(\d+)/.exec(d); if (m) ok(m[1]); });
  });
  // Quatre onglets se partagent les images : quatre fois moins d'attente.
  const TABS = 4;
  const open = async () => {
    const page = await (await fetch(`http://127.0.0.1:${port}/json/new?about:blank`, { method: "PUT" })).json();
    const ws = new WebSocket(page.webSocketDebuggerUrl);
    await new Promise((ok) => (ws.onopen = ok));
    let id = 0; const wait = new Map();
    ws.onmessage = (e) => { const m = JSON.parse(e.data); wait.get(m.id)?.(m.result); wait.delete(m.id); };
    const send = (method, params = {}) => new Promise((ok) => { wait.set(++id, ok); ws.send(JSON.stringify({ id, method, params })); });
    await send("Emulation.setDeviceMetricsOverride", { width: 720, height: 900, deviceScaleFactor: 1, mobile: false });
    await send("Page.navigate", { url: `file://${here}/${agent}-animation.html#render` });
    await new Promise((ok) => setTimeout(ok, 1000));
    return send;
  };
  const tabs = await Promise.all(Array.from({ length: TABS }, open));
  const { result } = await tabs[0]("Runtime.evaluate", { expression: "DURATION" });
  const frames = Math.round(result.value * FPS);
  // Volume mesuré sur la partie gardée, puis un simple gain : la dynamique du morceau ne change pas.
  const cut = ["-t", `${result.value}`, "-i", music];
  const measured = spawnSync("ffmpeg", ["-hide_banner", "-nostats", ...cut, "-af", "ebur128=framelog=quiet", "-f", "null", "-"], { encoding: "utf8" }).stderr;
  const loudness = Number(/Summary:[\s\S]*?I:\s+(-?[\d.]+) LUFS/.exec(measured)?.[1]);
  if (!Number.isFinite(loudness)) throw new Error("MUSIC : volume illisible");
  const sound = `volume=${(-24 - loudness).toFixed(2)}dB,afade=t=out:st=${result.value - 1.5}:d=1.5`;
  const encoder = spawn("ffmpeg", ["-v", "error", "-y", "-f", "image2pipe", "-framerate", `${FPS}`, "-i", "-", ...cut, "-map", "0:v", "-map", "1:a", "-map_metadata", "-1", "-af", sound, "-c:a", "aac", "-b:a", "96k", "-ar", "48000", "-ac", "2", "-c:v", "libx264", "-preset", "veryslow", "-crf", "24", "-profile:v", "high", "-level", "3.1", "-refs", "4", "-vf", "scale=out_color_matrix=bt709:out_range=tv", "-pix_fmt", "yuv420p", "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709", "-color_range", "tv", "-movflags", "+faststart", join(site, `${agent}.mp4`)], { stdio: ["pipe", "inherit", "inherit"] });
  const encoded = new Promise((ok, ko) => encoder.on("close", (code) => code ? ko(new Error(`ffmpeg : ${code}`)) : ok()));
  // Images passées directement à ffmpeg, dans l'ordre : rien sur le disque.
  for (let i = 0; i < frames; i += TABS) {
    const batch = await Promise.all(tabs.slice(0, frames - i).map(async (send, k) => {
      await send("Runtime.evaluate", { expression: `seek(${(i + k) / FPS})` });
      return Buffer.from((await send("Page.captureScreenshot", { format: "png", optimizeForSpeed: true })).data, "base64");
    }));
    for (const [k, png] of batch.entries()) {
      if (i + k === FPS) writeFileSync(join(dir, "poster.png"), png);
      if (!encoder.stdin.write(png)) await new Promise((ok) => encoder.stdin.once("drain", ok));
    }
  }
  encoder.stdin.end();
  await encoded;
  execFileSync("ffmpeg", ["-v", "error", "-y", "-i", join(dir, "poster.png"), "-q:v", "5", join(here, `${agent}.jpg`)]);
  // La maquette (build.py) et les tests iOS lisent la copie d'ici.
  if (agent === "claude") copyFileSync(join(site, "claude.mp4"), join(here, "claude.mp4"));
  console.log(`${result.value} s, ${frames} images`);
} finally {
  chrome.kill();
  await new Promise((ok) => setTimeout(ok, 500));
  rmSync(dir, { recursive: true, force: true });
}
