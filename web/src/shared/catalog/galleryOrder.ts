import type { ExerciseImage } from "../api/generated/model";

/** The gallery in position order (1..3); returns a new array and never trusts the order the server sent. */
export function inPositionOrder(images: readonly ExerciseImage[]): ExerciseImage[] {
  return [...images].sort((a, b) => a.position - b.position);
}
