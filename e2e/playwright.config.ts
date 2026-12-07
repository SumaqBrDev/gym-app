import { defineConfig, type PlaywrightTestConfig } from "@playwright/test";
import { API_URL, WEB_URL, frontendApiFromKey, suiteMode } from "./support/env";

const live = suiteMode().run;
const gradlew = process.platform === "win32" ? "gradlew.bat bootRun" : "./gradlew bootRun";

/**
 * Backend and web are started only when the live flow can run (secrets present); an already running server on the
 * same URL is reused. Postgres and SeaweedFS come from `infra/docker-compose.yml` and must be up (see README.md).
 */
const webServer: PlaywrightTestConfig["webServer"] = live
  ? [
      {
        command: gradlew,
        cwd: "../backend",
        url: `${API_URL}/actuator/health`,
        timeout: 240_000,
        reuseExistingServer: true,
        env: {
          CLERK_FRONTEND_API: `https://${frontendApiFromKey(process.env.CLERK_PUBLISHABLE_KEY ?? "")}`,
          CLERK_ALLOWED_PARTIES: WEB_URL,
        },
      },
      {
        command: `npm run dev -- --port ${new URL(WEB_URL).port} --strictPort`,
        cwd: "../web",
        url: WEB_URL,
        timeout: 120_000,
        reuseExistingServer: true,
        env: { VITE_API_BASE_URL: API_URL, VITE_CLERK_PUBLISHABLE_KEY: process.env.CLERK_PUBLISHABLE_KEY ?? "" },
      },
    ]
  : undefined;

export default defineConfig({
  testDir: "./tests",
  globalSetup: "./support/global.setup.ts",
  fullyParallel: false,
  workers: 1,
  retries: 0,
  // No HTML report in CI: it would embed request data. The JSON file lets the workflow prove the smoke really ran.
  reporter: process.env.CI ? [["github"], ["json", { outputFile: "test-results/results.json" }]] : "list",
  use: { baseURL: WEB_URL, locale: "en-US", trace: process.env.CI ? "off" : "retain-on-failure" },
  webServer,
});
