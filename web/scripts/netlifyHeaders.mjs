// Writes dist/_headers with the Content-Security-Policy for the Netlify deploy (postbuild step).
//
// The policy depends on two build-time values: the API origin (VITE_API_BASE_URL) and the Clerk Frontend API host,
// which is encoded in the publishable key (VITE_CLERK_PUBLISHABLE_KEY), and optionally an exact R2 host (VITE_R2_HOST). The remaining security headers are static and
// live in netlify.toml. The sources mirror the web block of infra/Caddyfile, which is no longer used in production.
import { mkdirSync, writeFileSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

/**
 * Decodes the Clerk Frontend API host from a publishable key (`pk_test_` or `pk_live_` plus base64 of `<host>$`).
 * @param {string} publishableKey
 * @returns {string} host without scheme, for example `clerk.example.com`
 */
export function clerkFrontendApiHost(publishableKey) {
  const match = /^pk_(?:test|live)_([A-Za-z0-9+/_-]+)={0,2}$/.exec(publishableKey ?? "");
  if (!match) throw new Error("VITE_CLERK_PUBLISHABLE_KEY is not a Clerk publishable key (expected pk_test_... or pk_live_...)");
  const host = Buffer.from(match[1], "base64url").toString("utf8").replace(/\$$/, "");
  if (!/^[a-z0-9.-]+\.[a-z]{2,}$/i.test(host)) throw new Error("VITE_CLERK_PUBLISHABLE_KEY is not a Clerk publishable key (the Frontend API host is not valid)");
  return host.toLowerCase();
}

/** @param {string | undefined} value */
function blank(value) {
  return value === undefined || value.trim() === "";
}

/**
 * Validates the build environment. A production Netlify build (`CONTEXT=production`) must define both values,
 * otherwise the deployed CSP would silently block the API or Clerk. Other contexts degrade to a stricter policy.
 * @param {Record<string, string | undefined>} env
 * @returns {{ apiOrigin: string | null, clerkHost: string | null, r2Host: string | null }}
 */
export function resolveBuildConfig(env) {
  const production = env.CONTEXT === "production";
  let apiOrigin = null;
  let clerkHost = null;
  let r2Host = null;

  if (!blank(env.VITE_API_BASE_URL)) {
    let url;
    try {
      url = new URL(env.VITE_API_BASE_URL.trim());
    } catch {
      throw new Error("VITE_API_BASE_URL must be an absolute http(s) URL, for example https://api.example.com");
    }
    if (url.protocol !== "https:" && url.protocol !== "http:") {
      throw new Error("VITE_API_BASE_URL must be an absolute http(s) URL, for example https://api.example.com");
    }
    if (production && url.protocol !== "https:") {
      throw new Error("VITE_API_BASE_URL must use https in a production build (CONTEXT=production)");
    }
    // The origin ends up verbatim in the CSP: refuse anything that could add a directive or a source.
    if (url.username || url.password || url.origin !== `${url.protocol}//${url.host}` || !/^[a-z0-9.-]+(:\d+)?$/i.test(url.host)) {
      throw new Error("VITE_API_BASE_URL must be a plain origin (scheme, host and optional port), for example https://api.example.com");
    }
    apiOrigin = url.origin;
  } else if (production) {
    throw new Error("VITE_API_BASE_URL is required for a production build (CONTEXT=production): set it in the Netlify site environment");
  }

  if (!blank(env.VITE_CLERK_PUBLISHABLE_KEY)) {
    clerkHost = clerkFrontendApiHost(env.VITE_CLERK_PUBLISHABLE_KEY.trim());
  } else if (production) {
    throw new Error("VITE_CLERK_PUBLISHABLE_KEY is required for a production build (CONTEXT=production): set it in the Netlify site environment");
  }

  if (!blank(env.VITE_R2_HOST)) {
    r2Host = env.VITE_R2_HOST.trim().toLowerCase();
    if (!/^[a-z0-9-]+\.r2\.cloudflarestorage\.com$/.test(r2Host)) {
      throw new Error("VITE_R2_HOST must be an exact R2 host, <account>.r2.cloudflarestorage.com (no wildcard, scheme or path)");
    }
  }

  return { apiOrigin, clerkHost, r2Host };
}

/**
 * Builds the Content-Security-Policy value, following Clerk's CSP guide. Clerk JS loads from the Frontend API
 * host; Clerk's abuse and fraud protection (Clerk Protect) loads scripts and frames from `*.protect.clerk.com`
 * and connects to it on non-443 ports, hence `:*`; Turnstile may frame a challenge; avatars come from
 * img.clerk.com and media is read and uploaded through signed R2 URLs.
 * With `r2Host` set, R2 is allowed for that exact host only instead of every `*.r2.cloudflarestorage.com`.
 * @param {{ apiOrigin: string | null, clerkHost: string | null, r2Host?: string | null }} config
 * @returns {string}
 */
export function buildCsp({ apiOrigin, clerkHost, r2Host = null }) {
  const clerk = clerkHost ? [`https://${clerkHost}`] : [];
  const api = apiOrigin ? [apiOrigin] : [];
  const r2 = r2Host ? `https://${r2Host}` : "https://*.r2.cloudflarestorage.com";
  const clerkProtect = "https://*.protect.clerk.com";
  const directives = [
    "default-src 'self'",
    ["script-src 'self'", ...clerk, "https://challenges.cloudflare.com", clerkProtect].join(" "),
    "style-src 'self' 'unsafe-inline'",
    `img-src 'self' data: blob: https://img.clerk.com ${r2}`,
    `media-src 'self' blob: ${r2}`,
    "font-src 'self' data:",
    [
      "connect-src 'self'",
      ...api,
      ...clerk,
      `${clerkProtect}:*`,
      "https://clerk-telemetry.com",
      "https://*.clerk-telemetry.com",
      r2,
    ].join(" "),
    "worker-src 'self' blob:",
    `frame-src 'self' https://challenges.cloudflare.com ${clerkProtect}`,
    "object-src 'none'",
    "base-uri 'self'",
    "form-action 'self'",
    "frame-ancestors 'none'",
  ];
  return directives.join("; ");
}

/**
 * Renders the Netlify `_headers` file content.
 * @param {{ apiOrigin: string | null, clerkHost: string | null, r2Host?: string | null }} config
 * @returns {string}
 */
export function buildHeadersFile(config) {
  return `/*\n  Content-Security-Policy: ${buildCsp(config)}\n`;
}

/**
 * Validates the environment and writes `<distDir>/_headers`. Nothing is written when validation fails.
 * @param {string} distDir
 * @param {Record<string, string | undefined>} env
 * @returns {string} path of the written file
 */
export function writeHeadersFile(distDir, env) {
  const config = resolveBuildConfig(env);
  const target = path.join(distDir, "_headers");
  mkdirSync(distDir, { recursive: true });
  writeFileSync(target, buildHeadersFile(config), "utf8");
  return target;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try {
    const distDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..", "dist");
    const target = writeHeadersFile(distDir, process.env);
    const config = resolveBuildConfig(process.env);
    if (!config.apiOrigin || !config.clerkHost) {
      console.warn("netlify-headers: VITE_API_BASE_URL or VITE_CLERK_PUBLISHABLE_KEY is unset; the CSP omits that source (allowed outside production only)");
    }
    console.log(`netlify-headers: wrote ${target}`);
  } catch (error) {
    console.error(`netlify-headers: ${error instanceof Error ? error.message : error}`);
    process.exit(1);
  }
}
