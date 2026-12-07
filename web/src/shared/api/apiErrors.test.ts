import { describe, expect, it } from "vitest";
import { errorCodeOf } from "./apiErrors";
import { ApiError } from "./mutator";

describe("errorCodeOf", () => {
  it("returns the stable code of an ApiError", () => {
    expect(errorCodeOf(new ApiError({ status: 409, code: "USERNAME_TAKEN", title: "taken" }))).toBe("USERNAME_TAKEN");
  });

  it("maps any other error to UNKNOWN and no error to null", () => {
    expect(errorCodeOf(new Error("boom"))).toBe("UNKNOWN");
    expect(errorCodeOf(null)).toBeNull();
  });
});
