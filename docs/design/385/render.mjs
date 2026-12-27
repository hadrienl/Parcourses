// Rend <agent>-animation.html en site/aide/agents/<agent>.mp4 (muet) et <agent>.jpg (image d'attente, ici). Node 22+, ffmpeg et chrome-headless-shell.
// Usage : CHROME=/chemin/chrome-headless-shell node docs/design/385/render.mjs claude|chatgpt
import { spawn, execFileSync } from "node:child_process";
import { copyFileSync, mkdtempSync, writeFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
const here = dirname(fileURLToPath(import.meta.url)), FPS = 24;
const agent = process.argv[2];
if (!["claude", "chatgpt"].includes(agent)) throw new Error("usage : render.mjs claude|chatgpt");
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
  await Promise.all(tabs.map(async (send, k) => {
    for (let i = k; i < frames; i += TABS) {
      await send("Runtime.evaluate", { expression: `seek(${i / FPS})` });
      const { data } = await send("Page.captureScreenshot", { format: "png", optimizeForSpeed: true });
      writeFileSync(join(dir, `${String(i).padStart(4, "0")}.png`), Buffer.from(data, "base64"));
    }
  }));
  const ff = (...a) => execFileSync("ffmpeg", ["-v", "error", "-y", ...a]);
  ff("-framerate", `${FPS}`, "-i", join(dir, "%04d.png"), "-an", "-c:v", "libx264", "-preset", "veryslow", "-crf", "24", "-profile:v", "high", "-level", "3.1", "-refs", "4", "-pix_fmt", "yuv420p", "-movflags", "+faststart", join(site, `${agent}.mp4`));
  ff("-i", join(dir, "0036.png"), "-q:v", "5", join(here, `${agent}.jpg`));
  // La maquette (build.py) et les tests iOS lisent la copie d'ici.
  if (agent === "claude") copyFileSync(join(site, "claude.mp4"), join(here, "claude.mp4"));
  console.log(`${result.value} s, ${frames} images`);
} finally {
  chrome.kill();
  await new Promise((ok) => setTimeout(ok, 500));
  rmSync(dir, { recursive: true, force: true });
}
