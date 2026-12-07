import type { CreateExerciseRequest, Equipment, Exercise, MuscleGroup, UpdateExerciseRequest } from "../../../shared/api/generated/model";

/** What the exercise form edits. `mediaId` is a READY upload waiting to be linked; `clearMedia` asks to drop the current media. */
export interface ExerciseValues {
  readonly name: string;
  readonly description: string;
  readonly muscleGroup: MuscleGroup;
  readonly equipment: Equipment;
  readonly mediaId: string | null;
  readonly clearMedia: boolean;
}

/** Body of `createExercise`: an empty description and a missing media are left out. */
export function toCreateRequest(values: ExerciseValues): CreateExerciseRequest {
  const description = values.description.trim();
  return {
    name: values.name.trim(),
    ...(description ? { description } : {}),
    muscleGroup: values.muscleGroup,
    equipment: values.equipment,
    ...(values.mediaId ? { mediaId: values.mediaId } : {}),
  };
}

/**
 * Body of `updateExercise`: the contract is strict, so only what differs from `exercise` is sent. A new media wins over
 * `clearMedia` (they cannot travel together), and an emptied description is not sent because the contract cannot clear it.
 */
export function toUpdateRequest(exercise: Exercise, values: ExerciseValues): UpdateExerciseRequest {
  const name = values.name.trim();
  const description = values.description.trim();
  return {
    ...(name !== exercise.name ? { name } : {}),
    ...(description && description !== (exercise.description ?? "") ? { description } : {}),
    ...(values.muscleGroup !== exercise.muscleGroup ? { muscleGroup: values.muscleGroup } : {}),
    ...(values.equipment !== exercise.equipment ? { equipment: values.equipment } : {}),
    ...(values.mediaId ? { mediaId: values.mediaId } : values.clearMedia ? { clearMedia: true } : {}),
  };
}
