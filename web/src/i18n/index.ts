import i18next, { type i18n, type Resource } from "i18next";
import { initReactI18next } from "react-i18next";
import en from "./en.json";
import es from "./es.json";
import ptBR from "./pt-BR.json";

export const SUPPORTED_LANGUAGES = ["es", "en", "pt-BR"] as const;
export type Language = (typeof SUPPORTED_LANGUAGES)[number];

/** Pre-login language default (localization A2). */
const DEFAULT_LANGUAGE: Language = "es";
/** Missing keys fall back to English instead of showing raw keys (localization: Translation completeness). */
const FALLBACK_LANGUAGE: Language = "en";

const resources: Resource = {
  es: { translation: es },
  en: { translation: en },
  "pt-BR": { translation: ptBR },
};

/** Picks the first supported language from the browser preferences, else `es`. */
export function resolveLanguage(preferred: readonly string[]): Language {
  for (const tag of preferred) {
    const exact = SUPPORTED_LANGUAGES.find((lang) => lang.toLowerCase() === tag.toLowerCase());
    if (exact) return exact;
    const base = SUPPORTED_LANGUAGES.find((lang) => lang === tag.split("-")[0]?.toLowerCase());
    if (base) return base;
  }
  return DEFAULT_LANGUAGE;
}

/** Creates an isolated i18n instance; tests may inject their own resources. */
export async function createI18n(language: Language, bundles: Resource = resources): Promise<i18n> {
  const instance = i18next.createInstance();
  await instance.use(initReactI18next).init({
    resources: bundles,
    lng: language,
    fallbackLng: FALLBACK_LANGUAGE,
    interpolation: { escapeValue: false },
  });
  return instance;
}
