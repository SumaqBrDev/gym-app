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
  const encoded = /^pk_(?:test|live)_(.+)$/.exec(publishableKey)?.[1];
  const host = encoded ? Buffer.from(encoded, "base64").toString("utf8") : "";
  if (!host.endsWith("$")) throw new Error("Not a Clerk publishable key");
  return host.slice(0, -1);
}

/** A gym code (3 to 20 lowercase letters or digits) that differs on every run, so repeated runs never clash. */
export function uniqueGymCode(now: number = Date.now()): string {
  const noise = Math.floor(Math.random() * 36 ** 2).toString(36).padStart(2, "0");
  return `e2e${now.toString(36)}${noise}`;
}

export const WEB_URL = process.env.E2E_WEB_URL ?? "http://localhost:5173";
export const API_URL = process.env.E2E_API_URL ?? "http://localhost:8080";
