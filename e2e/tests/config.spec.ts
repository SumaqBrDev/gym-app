import { expect, test } from "@playwright/test";
import { maskSecret } from "../support/mask";
import { assertDevelopmentInstance, frontendApiFromKey, missingEnv, shouldDeleteSuperadmin, suiteMode, uniqueGymCode } from "../support/env";

// Publishable keys are public by design; this one only encodes a host and is not a real instance.
const PUBLISHABLE_KEY = `pk_test_${Buffer.from("example-host.clerk.accounts.dev$").toString("base64")}`;

test.describe("suite configuration (runs without secrets)", () => {
  test("reports every missing variable by name, never by value", () => {
    expect(missingEnv({})).toEqual(["CLERK_SECRET_KEY", "CLERK_PUBLISHABLE_KEY", "E2E_SUPERADMIN_USERNAME", "E2E_SUPERADMIN_PASSWORD"]);
    expect(missingEnv({ CLERK_SECRET_KEY: "x", CLERK_PUBLISHABLE_KEY: "y", E2E_SUPERADMIN_USERNAME: "u", E2E_SUPERADMIN_PASSWORD: "p" })).toEqual([]);
  });

  test("treats blank values as missing", () => {
    expect(missingEnv({ CLERK_SECRET_KEY: "  ", CLERK_PUBLISHABLE_KEY: "y", E2E_SUPERADMIN_USERNAME: "u", E2E_SUPERADMIN_PASSWORD: "p" })).toEqual(["CLERK_SECRET_KEY"]);
  });

  test("derives the Clerk frontend API host from the publishable key", () => {
    expect(frontendApiFromKey(PUBLISHABLE_KEY)).toBe("example-host.clerk.accounts.dev");
    expect(() => frontendApiFromKey("not-a-key")).toThrow(/publishable key/i);
  });

  test("gym codes are unique per call and fit the 3-20 lowercase alphanumeric rule", () => {
    const first = uniqueGymCode(1_700_000_000_000);
    const second = uniqueGymCode(1_700_000_000_001);
    expect(first).toMatch(/^[a-z0-9]{3,20}$/);
    expect(second).toMatch(/^[a-z0-9]{3,20}$/);
    expect(first).not.toBe(second);
  });

  test("refuses a production publishable key", () => {
    const live = `pk_live_${Buffer.from("example-host.clerk.accounts.dev$").toString("base64")}`;
    expect(() => frontendApiFromKey(live)).toThrow(/publishable key/i);
  });

  test("only development keys pass the guard, and the error never contains a key", () => {
    const secret = "sk_live_super_secret_value";
    const ok = { CLERK_SECRET_KEY: "sk_test_a", CLERK_PUBLISHABLE_KEY: PUBLISHABLE_KEY };
    expect(() => assertDevelopmentInstance(ok)).not.toThrow();
    for (const env of [{ ...ok, CLERK_SECRET_KEY: secret }, { ...ok, CLERK_PUBLISHABLE_KEY: "pk_live_abc123" }, {}]) {
      let message = "";
      try {
        assertDevelopmentInstance(env);
      } catch (error) {
        message = String(error);
      }
      expect(message).toMatch(/development/i);
      expect(message).not.toContain(secret);
      expect(message).not.toContain("pk_live_abc123");
    }
  });

  test("deleting the superadmin is honoured only with development keys", () => {
    const test_ = { CLERK_SECRET_KEY: "sk_test_a", CLERK_PUBLISHABLE_KEY: PUBLISHABLE_KEY, E2E_DELETE_SUPERADMIN: "true" };
    expect(shouldDeleteSuperadmin(test_)).toBe(true);
    expect(shouldDeleteSuperadmin({ ...test_, CLERK_SECRET_KEY: "sk_live_a" })).toBe(false);
    expect(shouldDeleteSuperadmin({ ...test_, E2E_DELETE_SUPERADMIN: "false" })).toBe(false);
  });

  test("skips without Clerk keys, but throws in CI when keys exist and anything else is missing", () => {
    expect(suiteMode({}).run).toBe(false);
    expect(suiteMode({ CI: "true" }).run).toBe(false);
    expect(suiteMode({ CLERK_SECRET_KEY: "sk_test_a" }).run).toBe(false);
    expect(() => suiteMode({ CI: "true", CLERK_SECRET_KEY: "sk_test_a" })).toThrow(/CLERK_PUBLISHABLE_KEY/);
    const full = { CLERK_SECRET_KEY: "sk_test_a", CLERK_PUBLISHABLE_KEY: "pk_test_b", E2E_SUPERADMIN_USERNAME: "u", E2E_SUPERADMIN_PASSWORD: "p" };
    expect(suiteMode({ CI: "true", ...full }).run).toBe(true);
  });

  test("masks a password only inside GitHub Actions", () => {
    const lines: string[] = [];
    maskSecret("p4ss", { GITHUB_ACTIONS: "true" }, (line) => lines.push(line));
    maskSecret("p4ss", {}, (line) => lines.push(line));
    expect(lines).toEqual(["::add-mask::p4ss"]);
  });
});
