// Exécuter avec deno run --allow-read bench.ts photo1.jpg …
import { encode } from "./codec.ts";
import { cpuUsage } from "node:process";
for (const file of Deno.args) {
  const input = await Deno.readFile(file);
  const start = cpuUsage();
  const result = await encode(input);
  const elapsed = cpuUsage(start);
  console.log(
    file,
    result.full.length,
    result.thumb.length,
    (elapsed.user + elapsed.system) / 1000,
    "ms CPU",
    Deno.memoryUsage().rss / 1048576,
    "Mio RSS",
  );
}
