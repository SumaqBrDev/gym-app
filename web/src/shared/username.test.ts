import { describe, expect, it } from "vitest";
import { isValidUsername } from "./username";

describe("isValidUsername", () => {
  it.each(["abc", "ana-silva", "a-1", "a".repeat(30)])("accepts %s", (value) => {
    expect(isValidUsername(value)).toBe(true);
  });

  it.each(["ab", "", "ana.silva", "ana_silva", "-ana", "ana-", "Ana", "ana silva", "a".repeat(31)])("rejects %s", (value) => {
    expect(isValidUsername(value)).toBe(false);
  });
});
