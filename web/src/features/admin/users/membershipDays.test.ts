import { describe, expect, it } from "vitest";
import { isValidDay, oneMonthAfter, todayInZone } from "./membershipDays";

const at = (iso: string) => new Date(iso);

describe("todayInZone", () => {
  it("uses the gym's calendar when it differs from another zone around midnight", () => {
    const now = at("2026-03-01T02:00:00Z");

    expect(todayInZone("America/Lima", now)).toBe("2026-02-28");
    expect(todayInZone("Asia/Tokyo", now)).toBe("2026-03-01");
  });

  it("falls back to the browser's zone without one", () => {
    expect(todayInZone(undefined, at("2026-06-15T12:00:00Z"))).toMatch(/^2026-06-1[456]$/);
  });
});

describe("oneMonthAfter", () => {
  it("keeps the day of the month", () => {
    expect(oneMonthAfter("UTC", at("2026-05-15T12:00:00Z"))).toBe("2026-06-15");
  });

  it("clamps to the last day of a shorter month", () => {
    expect(oneMonthAfter("UTC", at("2026-01-31T12:00:00Z"))).toBe("2026-02-28");
    expect(oneMonthAfter("UTC", at("2028-01-31T12:00:00Z"))).toBe("2028-02-29");
  });

  it("rolls over the year", () => {
    expect(oneMonthAfter("UTC", at("2026-12-31T12:00:00Z"))).toBe("2027-01-31");
  });

  it("counts from the gym's today, not the browser's, across a midnight boundary", () => {
    const now = at("2026-03-01T02:00:00Z");

    expect(oneMonthAfter("America/Lima", now)).toBe("2026-03-28");
    expect(oneMonthAfter("Asia/Tokyo", now)).toBe("2026-04-01");
  });
});

describe("isValidDay", () => {
  it("accepts the limits of the API range", () => {
    expect(isValidDay("2000-01-01")).toBe(true);
    expect(isValidDay("2100-12-31")).toBe(true);
  });

  it("rejects days just outside the range", () => {
    expect(isValidDay("1999-12-31")).toBe(false);
    expect(isValidDay("2101-01-01")).toBe(false);
  });

  it("rejects malformed and impossible days", () => {
    expect(isValidDay("")).toBe(false);
    expect(isValidDay("2026-1-1")).toBe(false);
    expect(isValidDay("2026-02-30")).toBe(false);
    expect(isValidDay("2027-02-29")).toBe(false);
    expect(isValidDay("2028-02-29")).toBe(true);
  });
});
