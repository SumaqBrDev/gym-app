import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { afterEach, describe, expect, it } from "vitest";
// @ts-expect-error the build script is plain ESM JavaScript without type declarations
import { buildCsp, buildHeadersFile, clerkFrontendApiHost, resolveBuildConfig, writeHeadersFile } from "./netlifyHeaders.mjs";

// base64("example-host.clerk.accounts.dev$")
const TEST_KEY = "pk_test_ZXhhbXBsZS1ob3N0LmNsZXJrLmFjY291bnRzLmRldiQ";
// base64("clerk.gym.example.com$")
const LIVE_KEY = "pk_live_Y2xlcmsuZ3ltLmV4YW1wbGUuY29tJA";

describe("clerkFrontendApiHost", () => {
  it("decodes the Frontend API host from test and live publishable keys", () => {
    expect(clerkFrontendApiHost(TEST_KEY)).toBe("example-host.clerk.accounts.dev");
    expect(clerkFrontendApiHost(LIVE_KEY)).toBe("clerk.gym.example.com");
  });

  it("rejects values that are not publishable keys", () => {
    expect(() => clerkFrontendApiHost("not-a-key")).toThrow(/publishable key/i);
    expect(() => clerkFrontendApiHost("sk_test_abc")).toThrow(/publishable key/i);
    expect(() => clerkFrontendApiHost("pk_test_!!!")).toThrow(/publishable key/i);
  });
});

describe("resolveBuildConfig", () => {
  const env = { VITE_API_BASE_URL: "https://api.gym.example.com/", VITE_CLERK_PUBLISHABLE_KEY: LIVE_KEY };

  it("normalises the API base URL to its origin and derives the Clerk host", () => {
    expect(resolveBuildConfig({ ...env, CONTEXT: "production" })).toEqual({
      apiOrigin: "https://api.gym.example.com",
      clerkHost: "clerk.gym.example.com",
      r2Host: null,
    });
  });

  it("fails a production build when VITE_API_BASE_URL is missing or blank", () => {
    expect(() => resolveBuildConfig({ ...env, VITE_API_BASE_URL: "", CONTEXT: "production" })).toThrow(/VITE_API_BASE_URL/);
    expect(() => resolveBuildConfig({ ...env, VITE_API_BASE_URL: "  ", CONTEXT: "production" })).toThrow(/VITE_API_BASE_URL/);
  });

  it("fails a production build when VITE_CLERK_PUBLISHABLE_KEY is missing", () => {
    expect(() => resolveBuildConfig({ ...env, VITE_CLERK_PUBLISHABLE_KEY: undefined, CONTEXT: "production" })).toThrow(
      /VITE_CLERK_PUBLISHABLE_KEY/,
    );
  });

  it("fails on an API base URL that is not http(s)", () => {
    expect(() => resolveBuildConfig({ ...env, VITE_API_BASE_URL: "javascript:alert(1)", CONTEXT: "production" })).toThrow(/VITE_API_BASE_URL/);
    expect(() => resolveBuildConfig({ ...env, VITE_API_BASE_URL: "api.example.com", CONTEXT: "production" })).toThrow(/VITE_API_BASE_URL/);
  });

  it("tolerates missing values outside production and omits those sources", () => {
    expect(resolveBuildConfig({ CONTEXT: "deploy-preview" })).toEqual({ apiOrigin: null, clerkHost: null, r2Host: null });
    expect(resolveBuildConfig({})).toEqual({ apiOrigin: null, clerkHost: null, r2Host: null });
  });

  it("still rejects a present but malformed key outside production", () => {
    expect(() => resolveBuildConfig({ ...env, VITE_CLERK_PUBLISHABLE_KEY: "oops", CONTEXT: "deploy-preview" })).toThrow(/publishable key/i);
  });
});

describe("resolveBuildConfig hardening", () => {
  const env = { VITE_API_BASE_URL: "https://api.gym.example.com", VITE_CLERK_PUBLISHABLE_KEY: LIVE_KEY };

  it("requires https for the API origin in a production build but allows http elsewhere", () => {
    expect(() => resolveBuildConfig({ ...env, VITE_API_BASE_URL: "http://api.gym.example.com", CONTEXT: "production" })).toThrow(/https/);
    expect(resolveBuildConfig({ ...env, VITE_API_BASE_URL: "http://localhost:8080" }).apiOrigin).toBe("http://localhost:8080");
  });

  it("refuses an API URL that could inject CSP directives", () => {
    for (const bad of ["https://a.com;sandbox", "https://a.com';x", "https://a.com,b.com", "https://a_b.com"]) {
      expect(() => resolveBuildConfig({ ...env, VITE_API_BASE_URL: bad })).toThrow(/VITE_API_BASE_URL/);
    }
  });

  it("refuses credentials in the API URL", () => {
    expect(() => resolveBuildConfig({ ...env, VITE_API_BASE_URL: "https://user:pw@api.gym.example.com" })).toThrow(/VITE_API_BASE_URL/);
  });

  it("accepts an exact R2 host and rejects anything else", () => {
    expect(resolveBuildConfig({ ...env, VITE_R2_HOST: "abc123.r2.cloudflarestorage.com" }).r2Host).toBe("abc123.r2.cloudflarestorage.com");
    expect(resolveBuildConfig(env).r2Host).toBeNull();
    for (const bad of ["*.r2.cloudflarestorage.com", "xr2ycloudflarestoragezcom", "evil.com", "a.r2.cloudflarestorage.com;x", "https://a.r2.cloudflarestorage.com"]) {
      expect(() => resolveBuildConfig({ ...env, VITE_R2_HOST: bad })).toThrow(/VITE_R2_HOST/);
    }
  });
});

describe("buildCsp with an exact R2 host", () => {
  it("replaces the R2 wildcard in img, media and connect sources", () => {
    const csp = buildCsp({ apiOrigin: null, clerkHost: null, r2Host: "abc123.r2.cloudflarestorage.com" });
    expect(csp).toContain("https://abc123.r2.cloudflarestorage.com");
    expect(csp).not.toContain("*.r2.cloudflarestorage.com");
  });

  it("keeps the wildcard without it", () => {
    expect(buildCsp({ apiOrigin: null, clerkHost: null })).toContain("https://*.r2.cloudflarestorage.com");
  });
});

describe("netlify.toml", () => {
  const toml = readFileSync(path.join(path.dirname(fileURLToPath(import.meta.url)), "..", "netlify.toml"), "utf8");
  const redirects = toml
    .split("[[redirects]]")
    .slice(1)
    .map((chunk) => chunk.split("[[")[0]);
  const field = (block: string, name: string) => new RegExp(`^\\s*${name}\\s*=\\s*"?([^"\\n]+)"?`, "m").exec(block)?.[1];

  it("answers a missing asset with 404 before the SPA fallback, without force", () => {
    const froms = redirects.map((r) => field(r, "from"));
    const assets = froms.indexOf("/assets/*");
    expect(assets).toBeGreaterThanOrEqual(0);
    expect(assets).toBeLessThan(froms.indexOf("/*"));
    expect(field(redirects[assets], "status")).toBe("404");
    expect(redirects[assets]).not.toMatch(/force\s*=\s*true/);
  });

  it("revalidates the shell at / as well as /index.html", () => {
    expect(toml).toMatch(/for = "\/"\n\s+\[headers\.values\]\n\s+Cache-Control = "no-cache"/);
  });
});

describe("buildCsp", () => {
  const csp = buildCsp({ apiOrigin: "https://api.gym.example.com", clerkHost: "clerk.gym.example.com" });
  const directive = (name: string) => csp.split("; ").find((d) => d.startsWith(`${name} `)) ?? "";

  it("allows Clerk, Clerk Protect, Turnstile, the API and R2", () => {
    expect(directive("script-src")).toBe(
      "script-src 'self' https://clerk.gym.example.com https://challenges.cloudflare.com https://*.protect.clerk.com",
    );
    expect(directive("connect-src")).toBe(
      "connect-src 'self' https://api.gym.example.com https://clerk.gym.example.com https://*.protect.clerk.com:* https://clerk-telemetry.com https://*.clerk-telemetry.com https://*.r2.cloudflarestorage.com",
    );
    expect(directive("img-src")).toBe("img-src 'self' data: blob: https://img.clerk.com https://*.r2.cloudflarestorage.com");
    expect(directive("media-src")).toBe("media-src 'self' blob: https://*.r2.cloudflarestorage.com");
    expect(directive("worker-src")).toBe("worker-src 'self' blob:");
    expect(directive("frame-src")).toBe("frame-src 'self' https://challenges.cloudflare.com https://*.protect.clerk.com");
  });

  it("locks down everything else", () => {
    expect(directive("default-src")).toBe("default-src 'self'");
    expect(directive("object-src")).toBe("object-src 'none'");
    expect(directive("frame-ancestors")).toBe("frame-ancestors 'none'");
    expect(directive("base-uri")).toBe("base-uri 'self'");
    expect(directive("form-action")).toBe("form-action 'self'");
  });

  it("omits the API and Clerk sources when they are unknown", () => {
    const bare = buildCsp({ apiOrigin: null, clerkHost: null });
    expect(bare).toContain("script-src 'self' https://challenges.cloudflare.com https://*.protect.clerk.com;");
    expect(bare).not.toContain("null");
  });
});

describe("buildHeadersFile", () => {
  it("emits one CSP rule for every path", () => {
    const file = buildHeadersFile({ apiOrigin: "https://api.gym.example.com", clerkHost: null });
    expect(file).toMatch(/^\/\*\n {2}Content-Security-Policy: default-src 'self'; /);
    expect(file.endsWith("\n")).toBe(true);
  });
});

describe("writeHeadersFile", () => {
  let dir = "";
  afterEach(() => {
    if (dir) rmSync(dir, { recursive: true, force: true });
    dir = "";
  });

  it("writes dist/_headers and returns its path", () => {
    dir = mkdtempSync(path.join(tmpdir(), "headers-"));
    const out = writeHeadersFile(dir, { VITE_API_BASE_URL: "https://api.gym.example.com", VITE_CLERK_PUBLISHABLE_KEY: TEST_KEY, CONTEXT: "production" });
    expect(out).toBe(path.join(dir, "_headers"));
    const written = readFileSync(out, "utf8");
    expect(written).toContain("https://api.gym.example.com");
    expect(written).toContain("https://example-host.clerk.accounts.dev");
  });

  it("writes nothing when a production build is misconfigured", () => {
    dir = mkdtempSync(path.join(tmpdir(), "headers-"));
    expect(() => writeHeadersFile(dir, { CONTEXT: "production" })).toThrow(/VITE_API_BASE_URL/);
    expect(() => readFileSync(path.join(dir, "_headers"))).toThrow();
  });
});
