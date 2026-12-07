import { describe, expect, it } from "vitest";
import { composeIdentifier } from "./composeIdentifier";

describe("composeIdentifier", () => {
  it("joins gym code and username with an underscore", () => {
    expect(composeIdentifier("fitcentral", "ana")).toBe("fitcentral_ana");
  });

  it("trims and lowercases both parts", () => {
    expect(composeIdentifier("  FitCentral ", " Ana.Perez\t")).toBe("fitcentral_ana.perez");
  });

  it("uses the reserved platform code for the superadmin", () => {
    expect(composeIdentifier("platform", "root")).toBe("platform_root");
  });
});
