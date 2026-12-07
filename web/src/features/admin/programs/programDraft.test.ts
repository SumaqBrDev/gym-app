import { describe, expect, it } from "vitest";
import type { Program } from "../../../shared/api/generated/model";
import { fromProgram, moveExercise, toRequest, validateDraft, type DraftDay, type DraftProgram } from "./programDraft";

const ex = (key: string, over: Partial<DraftDay["exercises"][number]> = {}) => ({ key, exerciseId: `c-${key}`, name: key, sets: "3", reps: "10", ...over });
const valid = (): DraftProgram => ({ name: " Strength ", days: [{ weekday: 5, label: " Pull ", exercises: [ex("a", { id: "x1" })] }, { weekday: 1, label: "Push", exercises: [ex("b", { sets: "4", reps: "8" })] }] });

describe("validateDraft", () => {
  it("accepts a program that meets the backend rules", () => {
    expect(validateDraft(valid())).toEqual({});
  });

  it("flags a blank or overlong name, no days, blank or overlong labels and days without exercises", () => {
    expect(validateDraft({ name: " ", days: [] })).toEqual({ name: "nameRequired", days: "daysRequired" });
    expect(validateDraft({ name: "x".repeat(101), days: [{ weekday: 2, label: "", exercises: [] }, { weekday: 3, label: "y".repeat(51), exercises: [ex("a")] }] })).toEqual({
      name: "nameTooLong", "label:2": "labelRequired", "exercises:2": "exercisesRequired", "label:3": "labelTooLong",
    });
  });

  it("flags more than 30 exercises in a day", () => {
    const exercises = Array.from({ length: 31 }, (_, index) => ex(`e${index}`));
    expect(validateDraft({ name: "P", days: [{ weekday: 1, label: "L", exercises }] })).toEqual({ "exercises:1": "exercisesTooMany" });
  });

  it("flags sets above 20, reps above 100, zero, decimals and blanks", () => {
    const days = [{ weekday: 1, label: "L", exercises: [ex("a", { sets: "21" }), ex("b", { reps: "101" }), ex("c", { sets: "0" }), ex("d", { reps: "2.5" }), ex("e", { sets: "", reps: "20" }), ex("f", { sets: "20", reps: "100" })] }];
    expect(validateDraft({ name: "P", days })).toEqual({ "sets:a": "setsInvalid", "reps:b": "repsInvalid", "sets:c": "setsInvalid", "reps:d": "repsInvalid", "sets:e": "setsInvalid" });
  });
});

describe("toRequest", () => {
  it("trims, orders days by weekday, counts them and keeps an exercise id only when it has one", () => {
    expect(toRequest(valid())).toEqual({
      name: "Strength", daysPerWeek: 2,
      days: [
        { weekday: 1, label: "Push", exercises: [{ exerciseId: "c-b", sets: 4, reps: 8 }] },
        { weekday: 5, label: "Pull", exercises: [{ id: "x1", exerciseId: "c-a", sets: 3, reps: 10 }] },
      ],
    });
  });
});

describe("fromProgram", () => {
  it("turns a program into a draft that keeps the exercise ids and shows sets and reps as text", () => {
    const program = { id: "p", memberId: "m", createdBy: null, source: "TRAINER", name: "S", daysPerWeek: 1, active: false, days: [{ id: "d", weekday: 2, label: "L", exercises: [{ id: "x1", exerciseId: "c1", name: "Row", removed: false, sets: 3, reps: 12 }] }] } as Program;
    const draft = fromProgram(program);

    expect(draft.days[0]!.exercises[0]).toMatchObject({ id: "x1", exerciseId: "c1", name: "Row", sets: "3", reps: "12" });
    expect(toRequest(draft).days[0]!.exercises[0]).toEqual({ id: "x1", exerciseId: "c1", sets: 3, reps: 12 });
  });
});

describe("moveExercise", () => {
  const day: DraftDay = { weekday: 1, label: "L", exercises: [ex("a"), ex("b"), ex("c")] };

  it("moves an exercise one place and ignores moves past either end", () => {
    expect(moveExercise(day, 1, -1).exercises.map((item) => item.key)).toEqual(["b", "a", "c"]);
    expect(moveExercise(day, 1, 1).exercises.map((item) => item.key)).toEqual(["a", "c", "b"]);
    expect(moveExercise(day, 0, -1)).toBe(day);
    expect(moveExercise(day, 2, 1)).toBe(day);
  });
});
