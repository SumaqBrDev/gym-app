import type { Program, ProgramRequest } from "../../../shared/api/generated/model";

/** Backend limits of a program, mirrored here so the builder can report them before sending. */
export const LIMITS = { name: 100, label: 50, exercisesPerDay: 30, sets: 20, reps: 100 } as const;

export interface DraftExercise {
  /** Client-only identity of the row, stable while it is reordered. */
  readonly key: string;
  /** The program's own id of this exercise; absent for one added in this session. */
  readonly id?: string;
  readonly exerciseId: string;
  readonly name: string;
  /** Typed text; validated and parsed when the program is sent. */
  readonly sets: string;
  readonly reps: string;
}

export interface DraftDay {
  readonly weekday: number;
  readonly label: string;
  readonly exercises: readonly DraftExercise[];
}

export interface DraftProgram {
  readonly name: string;
  readonly days: readonly DraftDay[];
}

/** Field errors by path (`name`, `days`, `label:<weekday>`, `exercises:<weekday>`, `sets:<key>`, `reps:<key>`); the value is a message key under `admin.programs.builder.errors`. */
export type DraftErrors = Record<string, string>;

const isWholeNumberUpTo = (text: string, max: number) => /^\d+$/.test(text.trim()) && Number(text) >= 1 && Number(text) <= max;

/** Checks a draft against the backend rules; an empty result means it may be sent. */
export function validateDraft(draft: DraftProgram): DraftErrors {
  const errors: DraftErrors = {};
  if (draft.name.trim() === "") errors.name = "nameRequired";
  else if (draft.name.trim().length > LIMITS.name) errors.name = "nameTooLong";
  if (draft.days.length === 0) errors.days = "daysRequired";
  for (const day of draft.days) {
    if (day.label.trim() === "") errors[`label:${day.weekday}`] = "labelRequired";
    else if (day.label.trim().length > LIMITS.label) errors[`label:${day.weekday}`] = "labelTooLong";
    if (day.exercises.length === 0) errors[`exercises:${day.weekday}`] = "exercisesRequired";
    else if (day.exercises.length > LIMITS.exercisesPerDay) errors[`exercises:${day.weekday}`] = "exercisesTooMany";
    for (const exercise of day.exercises) {
      if (!isWholeNumberUpTo(exercise.sets, LIMITS.sets)) errors[`sets:${exercise.key}`] = "setsInvalid";
      if (!isWholeNumberUpTo(exercise.reps, LIMITS.reps)) errors[`reps:${exercise.key}`] = "repsInvalid";
    }
  }
  return errors;
}

/** The request body for a valid draft: trimmed, days by weekday, and an exercise `id` only for rows that came from the server. */
export function toRequest(draft: DraftProgram): ProgramRequest {
  const days = [...draft.days].sort((a, b) => a.weekday - b.weekday).map((day) => ({
    weekday: day.weekday,
    label: day.label.trim(),
    exercises: day.exercises.map((exercise) => ({
      ...(exercise.id ? { id: exercise.id } : {}),
      exerciseId: exercise.exerciseId,
      sets: Number(exercise.sets),
      reps: Number(exercise.reps),
    })),
  }));
  return { name: draft.name.trim(), daysPerWeek: days.length, days };
}

/** A new draft row for a catalog exercise. */
export const newExercise = (exerciseId: string, name: string): DraftExercise => ({ key: crypto.randomUUID(), exerciseId, name, sets: "3", reps: "10" });

/** The draft of an existing program, keeping the ids the backend needs to preserve each exercise. */
export function fromProgram(program: Program): DraftProgram {
  return {
    name: program.name,
    days: program.days.map((day) => ({
      weekday: day.weekday,
      label: day.label,
      exercises: day.exercises.map((exercise) => ({ key: exercise.id, id: exercise.id, exerciseId: exercise.exerciseId, name: exercise.name ?? "", sets: String(exercise.sets), reps: String(exercise.reps) })),
    })),
  };
}

/** Moves the exercise at `index` by one place (-1 up, +1 down); the same day object when it cannot move. */
export function moveExercise(day: DraftDay, index: number, delta: -1 | 1): DraftDay {
  const target = index + delta;
  if (target < 0 || target >= day.exercises.length) return day;
  const exercises = [...day.exercises];
  [exercises[index], exercises[target]] = [exercises[target]!, exercises[index]!];
  return { ...day, exercises };
}
