/** Variables the live flow needs. Names only: values are never printed. */
const REQUIRED = ["CLERK_SECRET_KEY", "CLERK_PUBLISHABLE_KEY", "E2E_SUPERADMIN_USERNAME", "E2E_SUPERADMIN_PASSWORD"] as const;

export type Env = Readonly<Record<string, string | undefined>>;

/** Names of the required variables that are unset or blank. */
export function missingEnv(env: Env = process.env): string[] {
  return REQUIRED.filter((name) => !env[name]?.trim());
}

/** Reads a variable that `missingEnv` already proved present. */
export function requiredEnv(name: (typeof REQUIRED)[number]): string {
  const value = process.env[name]?.trim();
  if (!value) throw new Error(`${name} is not set`);
  return value;
}

/** Host encoded in a Clerk publishable key (`pk_test_` + base64 of `<host>$`); it is the token issuer without the scheme. */
export function frontendApiFromKey(publishableKey: string): string {
  const encoded = /^pk_test_(.+)$/.exec(publishableKey)?.[1];
  const host = encoded ? Buffer.from(encoded, "base64").toString("utf8") : "";
  if (!host.endsWith("$")) throw new Error("Not a Clerk development publishable key");
  return host.slice(0, -1);
}

/**
 * The suite creates and deletes real users, so it may only talk to a Clerk development instance. The error names the
 * rule, never the key.
 */
export function assertDevelopmentInstance(env: Env = process.env): void {
  if (!env.CLERK_SECRET_KEY?.startsWith("sk_test_") || !env.CLERK_PUBLISHABLE_KEY?.startsWith("pk_test_")) {
    throw new Error("The E2E suite only runs against a Clerk development instance (sk_test_ and pk_test_ keys)");
  }
}

/** Deleting the superadmin is a CI cleanup, honoured only with development keys. */
export function shouldDeleteSuperadmin(env: Env = process.env): boolean {
  return env.E2E_DELETE_SUPERADMIN === "true" && !!env.CLERK_SECRET_KEY?.startsWith("sk_test_") && !!env.CLERK_PUBLISHABLE_KEY?.startsWith("pk_test_");
}

export type SuiteMode = { readonly run: true } | { readonly run: false; readonly reason: string };

/**
 * Run or skip the live flow. Without Clerk keys it skips; in CI, once the secret key is there, anything else missing
 * throws so a misconfigured pipeline fails instead of passing without testing anything.
 */
export function suiteMode(env: Env = process.env): SuiteMode {
  const missing = missingEnv(env);
  if (missing.length === 0) {
    assertDevelopmentInstance(env);
    return { run: true };
  }
  if (env.CI && env.CLERK_SECRET_KEY?.trim()) throw new Error(`E2E is misconfigured in CI, missing: ${missing.join(", ")}`);
  return { run: false, reason: `Live Clerk E2E skipped: set ${missing.join(", ")} (see e2e/README.md)` };
}

/** A gym code (3 to 20 lowercase letters or digits) that differs on every run, so repeated runs never clash. */
export function uniqueGymCode(now: number = Date.now()): string {
  const noise = Math.floor(Math.random() * 36 ** 2).toString(36).padStart(2, "0");
  return `e2e${now.toString(36)}${noise}`;
}

export const WEB_URL = process.env.E2E_WEB_URL ?? "http://localhost:5173";
export const API_URL = process.env.E2E_API_URL ?? "http://localhost:8080";
