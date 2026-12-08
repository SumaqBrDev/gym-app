import { fireEvent, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { renderWithProviders } from "../../test/renderWithProviders";
import { ExerciseThumbnail } from "./ExerciseThumbnail";

const step1 = { position: 1, mediaId: "m1", url: "https://cdn.test/1.png" };
const step2 = { position: 2, mediaId: "m2", url: "https://cdn.test/2.png" };

describe("ExerciseThumbnail", () => {
  it("shows the first gallery image as a decorative thumbnail", async () => {
    const { container } = await renderWithProviders(<ExerciseThumbnail images={[step2, step1]} mediaType="IMAGE" mediaUrl="https://cdn.test/legacy.png" />);

    const img = container.querySelector("img")!;
    expect(img).toHaveAttribute("src", "https://cdn.test/1.png");
    expect(img).toHaveAttribute("alt", "");
    expect(img).toHaveAttribute("decoding", "async");
  });

  it("falls back to an image or animation media when there is no gallery", async () => {
    const { container } = await renderWithProviders(<ExerciseThumbnail images={[]} mediaType="ANIMATION" mediaUrl="https://cdn.test/legacy.gif" />);
    expect(container.querySelector("img")).toHaveAttribute("src", "https://cdn.test/legacy.gif");
  });

  it("renders nothing for a video, or when there is no image at all", async () => {
    const video = await renderWithProviders(<ExerciseThumbnail images={[]} mediaType="VIDEO" mediaUrl="https://cdn.test/v.mp4" />);
    expect(video.container).toBeEmptyDOMElement();
    const none = await renderWithProviders(<ExerciseThumbnail images={[]} />);
    expect(none.container).toBeEmptyDOMElement();
  });

  it("disappears when the image fails to load", async () => {
    const { container } = await renderWithProviders(<ExerciseThumbnail images={[step1]} />);
    fireEvent.error(container.querySelector("img")!);
    expect(screen.queryByRole("presentation")).not.toBeInTheDocument();
    expect(container.querySelector("img")).toBeNull();
  });
});
