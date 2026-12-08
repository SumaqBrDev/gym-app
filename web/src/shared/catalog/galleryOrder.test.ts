import { describe, expect, it } from "vitest";
import { inPositionOrder } from "./galleryOrder";

const image = (position: number) => ({ position, mediaId: `m${position}`, url: `u${position}` });

describe("inPositionOrder", () => {
  it("sorts by position without touching the input", () => {
    const input = [image(3), image(1), image(2)];
    expect(inPositionOrder(input).map((i) => i.position)).toEqual([1, 2, 3]);
    expect(input.map((i) => i.position)).toEqual([3, 1, 2]);
  });
});
