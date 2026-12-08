import { describe, expect, it } from "vitest";
import type { Exercise } from "../../../shared/api/generated/model";
import { toCreateRequest, toUpdateRequest, type ExerciseValues } from "./exerciseRequests";

const exercise: Exercise = { id: "e1", scope: "GYM", name: "Bench press", description: "Press.", muscleGroup: "chest", equipment: "barbell", mediaType: "IMAGE", mediaUrl: "https://cdn.test/i.png", images: [] };
const values: ExerciseValues = { name: " Bench press ", description: "Press.", muscleGroup: "chest", equipment: "barbell", mediaId: null, clearMedia: false };

describe("toCreateRequest", () => {
  it("trims the name and leaves out an empty description and a missing media", () => {
    expect(toCreateRequest({ ...values, description: "  " })).toEqual({ name: "Bench press", muscleGroup: "chest", equipment: "barbell" });
  });

  it("includes the description and the uploaded media", () => {
    expect(toCreateRequest({ ...values, mediaId: "m1" })).toEqual({ name: "Bench press", description: "Press.", muscleGroup: "chest", equipment: "barbell", mediaId: "m1" });
  });
});

describe("toUpdateRequest", () => {
  it("sends only what changed (the body is strict)", () => {
    expect(toUpdateRequest(exercise, { ...values, name: "Incline press", equipment: "dumbbell" })).toEqual({ name: "Incline press", equipment: "dumbbell" });
  });

  it("is empty when nothing changed", () => {
    expect(toUpdateRequest(exercise, values)).toEqual({});
  });

  it("replaces the media with the uploaded one", () => {
    expect(toUpdateRequest(exercise, { ...values, mediaId: "m2" })).toEqual({ mediaId: "m2" });
  });

  it("removes the media with clearMedia, never together with a mediaId", () => {
    expect(toUpdateRequest(exercise, { ...values, clearMedia: true })).toEqual({ clearMedia: true });
    expect(toUpdateRequest(exercise, { ...values, clearMedia: true, mediaId: "m2" })).toEqual({ mediaId: "m2" });
  });

  it("does not send an emptied description: the contract cannot clear it", () => {
    expect(toUpdateRequest(exercise, { ...values, description: "" })).toEqual({});
  });
});
