import { describe, expect, it } from "vitest";
import { oneMonthAfter } from "./membershipDays";

describe("oneMonthAfter", () => {
  it("keeps the day of the month", () => {
    expect(oneMonthAfter(new Date(2026, 4, 15))).toBe("2026-06-15");
  });

  it("clamps to the last day of a shorter month", () => {
    expect(oneMonthAfter(new Date(2026, 0, 31))).toBe("2026-02-28");
    expect(oneMonthAfter(new Date(2028, 0, 31))).toBe("2028-02-29");
  });

  it("rolls over the year", () => {
    expect(oneMonthAfter(new Date(2026, 11, 31))).toBe("2027-01-31");
  });
});
