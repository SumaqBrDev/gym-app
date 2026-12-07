import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { Route, Routes } from "react-router";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { configureApi } from "../../../shared/api/mutator";
import { getGetExerciseQueryKey } from "../../../shared/api/generated/catalog/catalog";
import { renderWithProviders } from "../../../test/renderWithProviders";
import { ExerciseDetailPage } from "./ExerciseDetailPage";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

let current: Record<string, unknown>;
const patches: unknown[] = [];
let deleted = 0;
beforeEach(() => {
  patches.length = 0;
  deleted = 0;
  current = { id: "e1", scope: "GYM", name: "Bench press", description: "Press.", muscleGroup: "chest", equipment: "barbell", mediaType: "IMAGE", mediaUrl: "https://cdn.test/i.png" };
  server.use(
    http.get(`${BASE}/exercises/e1`, () => HttpResponse.json(current)),
    http.patch(`${BASE}/exercises/e1`, async ({ request }) => {
      const body = (await request.json()) as Record<string, unknown>;
      patches.push(body);
      current = { ...current, ...body, ...(body.clearMedia ? { mediaType: null, mediaUrl: null } : {}) };
      return HttpResponse.json(current);
    }),
    http.delete(`${BASE}/exercises/e1`, () => {
      deleted += 1;
      return new HttpResponse(null, { status: 204 });
    }),
  );
});
const render = () => renderWithProviders(<Routes><Route path="/admin/exercises" element={<p>Exercise list</p>} /><Route path="/admin/exercises/:id" element={<ExerciseDetailPage />} /></Routes>, { route: "/admin/exercises/e1" });

describe("custom exercise actions", () => {
  it("offers no edit or delete for a global exercise", async () => {
    current = { ...current, scope: "GLOBAL" };
    await render();
    await screen.findByRole("heading", { name: "Bench press" });

    expect(screen.queryByRole("button", { name: "Edit" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Delete" })).not.toBeInTheDocument();
  });

  it("edits a custom exercise sending only the changed fields and shows the result", async () => {
    await render();
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Edit" }));
    expect(screen.getByLabelText("Name")).toHaveValue("Bench press");
    await actor.clear(screen.getByLabelText("Name"));
    await actor.type(screen.getByLabelText("Name"), "Incline press");
    await actor.click(screen.getByRole("button", { name: "Save changes" }));

    expect(await screen.findByRole("heading", { name: "Incline press" })).toBeInTheDocument();
    expect(patches).toEqual([{ name: "Incline press" }]);
  });

  it("does not let the description be emptied and keeps the form open with a hint", async () => {
    await render();
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Edit" }));
    await actor.clear(screen.getByLabelText("Description"));
    await actor.click(screen.getByRole("button", { name: "Save changes" }));

    expect(await screen.findByText("A description cannot be removed; edit it instead.")).toBeInTheDocument();
    expect(screen.getByLabelText("Description")).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByRole("button", { name: "Save changes" })).toBeInTheDocument();
    expect(patches).toHaveLength(0);

    await actor.type(screen.getByLabelText("Description"), "Press hard.");
    expect(screen.queryByText("A description cannot be removed; edit it instead.")).not.toBeInTheDocument();
    await actor.click(screen.getByRole("button", { name: "Save changes" }));
    await waitFor(() => expect(patches).toEqual([{ description: "Press hard." }]));
  });

  it("adopts a change made elsewhere while the edit form is untouched", async () => {
    const { queryClient } = await render();
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Edit" }));
    current = { ...current, name: "Renamed by Bea" };
    await queryClient.invalidateQueries({ queryKey: getGetExerciseQueryKey("e1") });

    await waitFor(() => expect(screen.getByLabelText("Name")).toHaveValue("Renamed by Bea"));
    expect(screen.queryByText(/updated elsewhere/)).not.toBeInTheDocument();
  });

  it("keeps the edit in progress and offers a reload when the exercise changed elsewhere", async () => {
    const { queryClient } = await render();
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Edit" }));
    await actor.type(screen.getByLabelText("Name"), " mine");
    current = { ...current, description: "Changed by Bea" };
    await queryClient.invalidateQueries({ queryKey: getGetExerciseQueryKey("e1") });

    expect(await screen.findByText(/updated elsewhere/)).toBeInTheDocument();
    expect(screen.getByLabelText("Name")).toHaveValue("Bench press mine");
    await actor.click(screen.getByRole("button", { name: "Reload" }));
    expect(screen.getByLabelText("Name")).toHaveValue("Bench press");
    expect(screen.getByLabelText("Description")).toHaveValue("Changed by Bea");
    expect(screen.queryByText(/updated elsewhere/)).not.toBeInTheDocument();
    expect(patches).toHaveLength(0);
  });

  it("diffs against the exercise the form was opened with, so a change by another admin is not reverted", async () => {
    const { queryClient } = await render();
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Edit" }));
    await actor.type(screen.getByLabelText("Name"), " mine");
    current = { ...current, description: "Changed by Bea" };
    await queryClient.invalidateQueries({ queryKey: getGetExerciseQueryKey("e1") });
    await screen.findByText(/updated elsewhere/);
    await actor.click(screen.getByRole("button", { name: "Save changes" }));

    await waitFor(() => expect(patches).toEqual([{ name: "Bench press mine" }]));
  });

  it("removes the media with clearMedia", async () => {
    await render();
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Edit" }));
    await actor.click(screen.getByLabelText("Remove the current media"));
    await actor.click(screen.getByRole("button", { name: "Save changes" }));

    expect(await screen.findByText("No media.")).toBeInTheDocument();
    expect(patches).toEqual([{ clearMedia: true }]);
  });

  it("cancels the edit without sending anything", async () => {
    await render();
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Edit" }));
    await actor.click(screen.getByRole("button", { name: "Cancel" }));

    expect(screen.getByRole("button", { name: "Edit" })).toBeInTheDocument();
    expect(patches).toHaveLength(0);
  });

  it("deletes after a confirmation that explains the archive, then returns to the list", async () => {
    await render();
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Delete" }));

    expect(screen.getByRole("dialog", { name: "Delete exercise" })).toHaveTextContent("it is archived instead");
    await actor.click(screen.getByRole("button", { name: "Delete exercise" }));

    expect(await screen.findByText("Exercise list")).toBeInTheDocument();
    await waitFor(() => expect(deleted).toBe(1));
  });

  it("keeps the exercise when the confirmation is cancelled", async () => {
    await render();
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Delete" }));
    await actor.click(screen.getByRole("button", { name: "Cancel" }));

    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(deleted).toBe(0);
  });
});
