import type {
  CreatePlatformExerciseRequest, Equipment, ExerciseTranslation, ExerciseTranslations, MuscleGroup, PlatformExercise, UpdatePlatformExerciseRequest,
} from "../../../shared/api/generated/model";
import { EXERCISE_LANGUAGES } from "./translationFor";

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

/**
 * Body of `updatePlatformExercise`: only what differs from `exercise` is sent. The API replaces the translations as a
 * whole, so if any language changed all three are sent. It has no way to clear the media, so there is no such field.
 */
export function toUpdatePlatformRequest(exercise: PlatformExercise, values: PlatformExerciseValues): UpdatePlatformExerciseRequest {
  const translations = trimmedAll(values.translations);
  const translated = EXERCISE_LANGUAGES.some((language) => translations[language].name !== exercise.translations[language].name || translations[language].description !== exercise.translations[language].description);
  return {
    ...(translated ? { translations } : {}),
    ...(values.muscleGroup !== exercise.muscleGroup ? { muscleGroup: values.muscleGroup } : {}),
    ...(values.equipment !== exercise.equipment ? { equipment: values.equipment } : {}),
    ...(values.mediaId ? { mediaId: values.mediaId } : {}),
  };
}
