import type {
  CreatePlatformExerciseRequest, Equipment, ExerciseTranslation, ExerciseTranslations, MuscleGroup, PlatformExercise, UpdatePlatformExerciseRequest,
} from "../../../shared/api/generated/model";
import { EXERCISE_LANGUAGES, type ExerciseLanguage } from "./translationFor";

/** What the global exercise form edits. `mediaId` is a READY upload waiting to be linked. */
export interface PlatformExerciseValues {
  readonly translations: ExerciseTranslations;
  readonly muscleGroup: MuscleGroup;
  readonly equipment: Equipment;
  readonly mediaId: string | null;
}

const trimmed = (translation: ExerciseTranslation): ExerciseTranslation => ({ name: translation.name.trim(), description: translation.description.trim() });

const trimmedAll = (translations: ExerciseTranslations): ExerciseTranslations => ({
  es: trimmed(translations.es), en: trimmed(translations.en), "pt-BR": trimmed(translations["pt-BR"]),
});

/** Body of `createPlatformExercise`: every translation is required; a missing media is left out. */
export function toCreatePlatformRequest(values: PlatformExerciseValues): CreatePlatformExerciseRequest {
  return {
    translations: trimmedAll(values.translations),
    muscleGroup: values.muscleGroup,
    equipment: values.equipment,
    ...(values.mediaId ? { mediaId: values.mediaId } : {}),
  };
}

const sameTranslation = (a: ExerciseTranslation, b: ExerciseTranslation) => a.name === b.name && a.description === b.description;

/** Languages whose text in `values` differs from `base`. */
function changedLanguages(base: ExerciseTranslations, values: ExerciseTranslations): readonly ExerciseLanguage[] {
  const edited = trimmedAll(values);
  return EXERCISE_LANGUAGES.filter((language) => !sameTranslation(edited[language], base[language]));
}

/** True when a language the user edited since `snapshot` was also changed on the server (`fresh`): saving would overwrite it. */
export function hasTranslationConflict(snapshot: PlatformExercise, fresh: PlatformExercise, values: PlatformExerciseValues): boolean {
  return changedLanguages(snapshot.translations, values.translations).some((language) => !sameTranslation(snapshot.translations[language], fresh.translations[language]));
}

/**
 * Body of `updatePlatformExercise`: only what differs from `snapshot` (the exercise the form was opened with) is sent. The API
 * replaces the translations as a whole, so if any language changed all three are sent: the edited ones from the form and the
 * rest from `fresh`, the current server copy, so a change made elsewhere is not reverted. It has no way to clear the media.
 */
export function toUpdatePlatformRequest(snapshot: PlatformExercise, values: PlatformExerciseValues, fresh: PlatformExercise = snapshot): UpdatePlatformExerciseRequest {
  const edited = trimmedAll(values.translations);
  const changed = changedLanguages(snapshot.translations, values.translations);
  const translations: ExerciseTranslations = {
    es: changed.includes("es") ? edited.es : fresh.translations.es,
    en: changed.includes("en") ? edited.en : fresh.translations.en,
    "pt-BR": changed.includes("pt-BR") ? edited["pt-BR"] : fresh.translations["pt-BR"],
  };
  return {
    ...(changed.length > 0 ? { translations } : {}),
    ...(values.muscleGroup !== snapshot.muscleGroup ? { muscleGroup: values.muscleGroup } : {}),
    ...(values.equipment !== snapshot.equipment ? { equipment: values.equipment } : {}),
    ...(values.mediaId ? { mediaId: values.mediaId } : {}),
  };
}
