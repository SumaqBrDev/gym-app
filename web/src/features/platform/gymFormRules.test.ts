import { describe, expect, it } from "vitest";
import type { Gym } from "../../shared/api/generated/model";
import { buildGymPatch, listTimeZones, sameGymValues, validateGymForm, type GymFormValues } from "./gymFormRules";

const valid: GymFormValues = { code: "fitcentral", name: "Fit Central", language: "es", timezone: "America/Lima", validUntil: "2027-01-31" };

const gym: Gym = {
  id: "g1",
  code: "fitcentral",
  name: "Fit Central",
  language: "es",
  timezone: "America/Lima",
  status: "ACTIVE",
  validUntil: "2027-01-31",
  logoMediaId: null,
  memberSelfRegistration: false,
};

describe("validateGymForm", () => {
  it("accepts a complete valid form", () => {
    expect(validateGymForm(valid, { includeCode: true })).toEqual({});
  });

  it.each(["ab", "fit_central", "a".repeat(21), "Fit Central", ""])("rejects the code %j", (code) => {
    expect(validateGymForm({ ...valid, code }, { includeCode: true }).code).toBe("codeInvalid");
  });

  it("normalizes the code (trim, lowercase) before checking it", () => {
    expect(validateGymForm({ ...valid, code: "  FitCentral " }, { includeCode: true })).toEqual({});
  });

  it("reserves the platform code", () => {
    expect(validateGymForm({ ...valid, code: "Platform" }, { includeCode: true }).code).toBe("codeReserved");
  });

  it("ignores the code when editing", () => {
    expect(validateGymForm({ ...valid, code: "" }, { includeCode: false })).toEqual({});
  });

  it("requires a name of 1 to 100 characters", () => {
    expect(validateGymForm({ ...valid, name: "   " }, { includeCode: true }).name).toBe("nameRequired");
    expect(validateGymForm({ ...valid, name: "x".repeat(101) }, { includeCode: true }).name).toBe("nameTooLong");
    expect(validateGymForm({ ...valid, name: "x".repeat(100) }, { includeCode: true }).name).toBeUndefined();
  });

  it("requires a timezone and a valid-until date", () => {
    const errors = validateGymForm({ ...valid, timezone: "", validUntil: "" }, { includeCode: true });
    expect(errors).toEqual({ timezone: "timezoneRequired", validUntil: "validUntilRequired" });
  });
});

describe("buildGymPatch", () => {
  it("sends only the fields that changed and never code or status", () => {
    const patch = buildGymPatch(gym, { ...valid, name: "  Fit Central Lima ", validUntil: "2027-06-30" });

    expect(patch).toEqual({ name: "Fit Central Lima", validUntil: "2027-06-30" });
    expect(patch).not.toHaveProperty("code");
    expect(patch).not.toHaveProperty("status");
  });

  it("is empty when nothing changed", () => {
    expect(buildGymPatch(gym, valid)).toEqual({});
  });
});

describe("sameGymValues", () => {
  it("compares the trimmed name so surrounding whitespace is not a change", () => {
    expect(sameGymValues(valid, { ...valid, name: "  Fit Central " })).toBe(true);
  });

  it("detects a real difference in any field", () => {
    expect(sameGymValues(valid, { ...valid, timezone: "America/Bogota" })).toBe(false);
    expect(sameGymValues(valid, { ...valid, name: "Fit Central 2" })).toBe(false);
  });
});

describe("listTimeZones", () => {
  it("lists IANA zones, sorted", () => {
    const zones = listTimeZones();
    expect(zones).toContain("America/Sao_Paulo");
    expect(zones).toEqual([...zones].sort());
  });

  it("keeps the current zone selectable even when the runtime list lacks it", () => {
    expect(listTimeZones("Mars/Olympus")).toContain("Mars/Olympus");
  });
});
