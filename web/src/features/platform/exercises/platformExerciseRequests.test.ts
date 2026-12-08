import { describe, expect, it } from "vitest";
import type { PlatformExercise } from "../../../shared/api/generated/model";
import { toCreatePlatformRequest, toUpdatePlatformRequest, type PlatformExerciseValues } from "./platformExerciseRequests";

const translations = {
  es: { name: "Press", description: "Empujar." },
  en: { name: "Press", description: "Push." },
  "pt-BR": { name: "Supino", description: "Empurrar." },
};
const exercise: PlatformExercise = { id: "e1", muscleGroup: "chest", equipment: "barbell", archived: false, mediaType: "IMAGE", mediaUrl: "https://cdn.test/i.png", translations, images: [] };
const values: PlatformExerciseValues = { translations, muscleGroup: "chest", equipment: "barbell", mediaId: null };

describe("toCreatePlatformRequest", () => {
  it("trims every translation and leaves a missing media out", () => {
    const padded = { ...values, translations: { ...translations, en: { name: "  Press ", description: " Push. " } } };

    expect(toCreatePlatformRequest(padded)).toEqual({ translations, muscleGroup: "chest", equipment: "barbell" });
  });

  it("links the uploaded media", () => {
    expect(toCreatePlatformRequest({ ...values, mediaId: "m1" })).toMatchObject({ mediaId: "m1" });
  });
});

describe("toUpdatePlatformRequest", () => {
  it("sends nothing when nothing changed", () => {
    expect(toUpdatePlatformRequest(exercise, values)).toEqual({});
  });

  it("sends only the changed scalar fields", () => {
    expect(toUpdatePlatformRequest(exercise, { ...values, muscleGroup: "back", mediaId: "m2" })).toEqual({ muscleGroup: "back", mediaId: "m2" });
  });

  it("sends all three languages when one of them changed, because the API replaces them together", () => {
    const edited = { ...values, translations: { ...translations, "pt-BR": { name: "Supino reto", description: "Empurrar." } } };

    expect(toUpdatePlatformRequest(exercise, edited)).toEqual({ translations: edited.translations });
  });
});
