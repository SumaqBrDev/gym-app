import { describe, expect, it } from "vitest";
import en from "./en.json";
import es from "./es.json";
import { createI18n, resolveLanguage, SUPPORTED_LANGUAGES } from "./index";
import ptBR from "./pt-BR.json";

type Tree = { [key: string]: string | Tree };

function flatten(tree: Tree, prefix = ""): Record<string, string> {
  return Object.entries(tree).reduce<Record<string, string>>((acc, [key, value]) => {
    const path = prefix ? `${prefix}.${key}` : key;
    return typeof value === "string" ? { ...acc, [path]: value } : { ...acc, ...flatten(value, path) };
  }, {});
}

const locales = { es: flatten(es), en: flatten(en), "pt-BR": flatten(ptBR) };

describe("translation completeness", () => {
  it("has at least one key (guards against an empty-vs-empty pass)", () => {
    expect(Object.keys(locales.en).length).toBeGreaterThan(0);
  });

  it.each(["es", "pt-BR"] as const)("%s has exactly the same keys as en", (locale) => {
    expect(Object.keys(locales[locale]).sort()).toEqual(Object.keys(locales.en).sort());
  });

  it.each(["es", "en", "pt-BR"] as const)("%s has no empty values", (locale) => {
    const empty = Object.entries(locales[locale]).filter(([, value]) => value.trim() === "");
    expect(empty).toEqual([]);
  });
});

describe("resolveLanguage", () => {
  it("keeps a supported language", () => {
    expect(resolveLanguage(["pt-BR", "en"])).toBe("pt-BR");
  });

  it("maps a regional variant to the supported base language", () => {
    expect(resolveLanguage(["en-US"])).toBe("en");
    expect(resolveLanguage(["es-AR"])).toBe("es");
  });

  it("defaults to es when nothing is supported", () => {
    expect(resolveLanguage(["fr-FR", "de"])).toBe("es");
    expect(resolveLanguage([])).toBe("es");
  });

  it("exposes the three supported languages", () => {
    expect([...SUPPORTED_LANGUAGES]).toEqual(["es", "en", "pt-BR"]);
  });
});

describe("fallback", () => {
  it("shows the en text when a key is missing in the active language", async () => {
    const i18n = await createI18n("pt-BR", { "pt-BR": { translation: {} }, en: { translation: { greeting: "Hello" } } });

    expect(i18n.t("greeting")).toBe("Hello");
  });
});
