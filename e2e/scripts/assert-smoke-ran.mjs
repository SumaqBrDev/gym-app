// Fails unless the live smoke test ran and passed. A skipped smoke would otherwise leave the job green.
import { readFileSync } from "node:fs";

const report = JSON.parse(readFileSync(process.argv[2] ?? "test-results/results.json", "utf8"));
const tests = [];
const walk = (suite) => {
  for (const spec of suite.specs ?? []) if (spec.file?.endsWith("smoke.spec.ts")) tests.push(...spec.tests);
  for (const child of suite.suites ?? []) walk(child);
};
report.suites.forEach(walk);

const passed = tests.length > 0 && tests.every((test) => test.status === "expected" && test.results.at(-1)?.status === "passed");
if (!passed) {
  console.error(`The smoke test did not run to a pass (${tests.length} found, statuses: ${tests.map((test) => test.status).join(", ") || "none"})`);
  process.exit(1);
}
console.log("The smoke test ran and passed");
