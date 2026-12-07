import { expect, test } from "@playwright/test";
import { frontendApiFromKey, missingEnv, uniqueGymCode } from "../support/env";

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
});
