import type { ExerciseTranslation, ExerciseTranslations } from "../../../shared/api/generated/model";

/** The languages a global exercise is translated into, in the order the forms and previews show them. */
export const EXERCISE_LANGUAGES = ["es", "en", "pt-BR"] as const;
export type ExerciseLanguage = (typeof EXERCISE_LANGUAGES)[number];

/** The translation in the user's language; English when the language is not one of the three. */
export function translationFor(translations: ExerciseTranslations, language: string): ExerciseTranslation {
  const known = EXERCISE_LANGUAGES.find((lang) => lang === language);
  return translations[known ?? "en"];
}
