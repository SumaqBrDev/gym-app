import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "../../test/renderWithProviders";
import type { ExerciseImage } from "../api/generated/model";
import { ExerciseGalleryEditor } from "./ExerciseGalleryEditor";

const upload = vi.fn<(file: File, purpose: string) => Promise<string | null>>();
let uploadStatus = "idle";
vi.mock("../media/useMediaUpload", () => ({
  useMediaUpload: () => ({ upload, status: uploadStatus, percent: 0, errorKey: null }),
}));

const image = (position: number): ExerciseImage => ({ position, mediaId: `m${position}`, url: `https://cdn.test/${position}.png` });
const png = (name = "new.png") => new File(["x"], name, { type: "image/png" });
const render = (images: ExerciseImage[], extra: { pending?: boolean; errorMessage?: string | null } = {}) => {
  const onSave = vi.fn();
  return renderWithProviders(<ExerciseGalleryEditor images={images} pending={extra.pending ?? false} errorMessage={extra.errorMessage} onSave={onSave} />).then((view) => ({ ...view, onSave }));
};
const slot = (position: number) => screen.getByRole("listitem", { name: `Image ${position}` });

beforeEach(() => {
  upload.mockReset();
  uploadStatus = "idle";
});

describe("ExerciseGalleryEditor", () => {
  it("lists the current images in order with Save disabled until something changes", async () => {
    await render([image(1), image(2)]);

    expect(screen.getAllByRole("listitem")).toHaveLength(2);
    expect(within(slot(1)).getByRole("img")).toHaveAttribute("src", "https://cdn.test/1.png");
    expect(screen.getByRole("button", { name: "Save images" })).toBeDisabled();
  });

  it("uploads a file for the EXERCISE_MEDIA purpose, appends it and saves the media ids in order", async () => {
    upload.mockResolvedValue("m9");
    const user = userEvent.setup();
    const { onSave } = await render([image(1)]);

    await user.upload(screen.getByLabelText("Add image"), png());
    await waitFor(() => expect(screen.getAllByRole("listitem")).toHaveLength(2));
    expect(upload).toHaveBeenCalledWith(expect.any(File), "EXERCISE_MEDIA");
    await user.click(screen.getByRole("button", { name: "Save images" }));

    expect(onSave).toHaveBeenCalledWith(["m1", "m9"]);
  });

  it("reorders with the move buttons, keeping identity by media id", async () => {
    const user = userEvent.setup();
    const { onSave } = await render([image(1), image(2), image(3)]);

    expect(screen.getByRole("button", { name: "Move image 1 up" })).toBeDisabled();
    expect(screen.getByRole("button", { name: "Move image 3 down" })).toBeDisabled();
    await user.click(screen.getByRole("button", { name: "Move image 1 down" }));
    await user.click(screen.getByRole("button", { name: "Move image 3 up" }));
    await user.click(screen.getByRole("button", { name: "Save images" }));

    expect(onSave).toHaveBeenCalledWith(["m2", "m3", "m1"]);
  });

  it("removes an image, and can save an empty gallery", async () => {
    const user = userEvent.setup();
    const { onSave } = await render([image(1)]);

    await user.click(screen.getByRole("button", { name: "Remove image 1" }));
    expect(screen.getByText("No images yet.")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Save images" }));

    expect(onSave).toHaveBeenCalledWith([]);
  });

  it("does not accept a fourth image", async () => {
    await render([image(1), image(2), image(3)]);

    expect(screen.getByLabelText("Add image")).toBeDisabled();
    expect(screen.getByText("The gallery already has 3 images.")).toBeInTheDocument();
  });

  it("refuses a file that is not png, jpeg or webp without uploading it", async () => {
    const user = userEvent.setup({ applyAccept: false });
    await render([]);

    await user.upload(screen.getByLabelText("Add image"), new File(["x"], "move.gif", { type: "image/gif" }));

    expect(upload).not.toHaveBeenCalled();
    expect(screen.getByRole("alert")).toHaveTextContent("Only PNG, JPEG or WebP images are accepted.");
  });

  it("keeps the gallery unchanged when an upload fails", async () => {
    upload.mockResolvedValue(null);
    const user = userEvent.setup();
    await render([image(1)]);

    await user.upload(screen.getByLabelText("Add image"), png());

    await waitFor(() => expect(upload).toHaveBeenCalled());
    expect(screen.getAllByRole("listitem")).toHaveLength(1);
    expect(screen.getByRole("button", { name: "Save images" })).toBeDisabled();
  });

  it("blocks Save while an upload is running or the save is pending, and shows the save error", async () => {
    uploadStatus = "uploading";
    await render([image(1)], { pending: true, errorMessage: "Could not save." });

    expect(screen.getByRole("button", { name: "Saving..." })).toBeDisabled();
    expect(screen.getByRole("alert")).toHaveTextContent("Could not save.");
    expect(screen.getByLabelText("Add image")).toBeDisabled();
  });
});
