import { fireEvent, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { Route, Routes } from "react-router";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { configureApi } from "../../../shared/api/mutator";
import { renderWithProviders } from "../../../test/renderWithProviders";
import { CreateExercisePage } from "./CreateExercisePage";

const BASE = "http://api.test";
const STORAGE = "https://storage.test/ex";
const CORS = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Methods": "PUT", "Access-Control-Allow-Headers": "*" };
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

const posts: unknown[] = [];
beforeEach(() => {
  posts.length = 0;
  server.use(
    http.post(`${BASE}/media/uploads`, () => HttpResponse.json({ id: "m1", uploadUrl: STORAGE, expiresAt: "2030-01-01T00:00:00Z", headers: { "Content-Type": "image/png" } }, { status: 201 })),
    http.options(STORAGE, () => new HttpResponse(null, { status: 204, headers: CORS })),
    http.put(STORAGE, () => new HttpResponse(null, { status: 200, headers: CORS })),
    http.post(`${BASE}/media/uploads/m1:complete`, () => HttpResponse.json({ id: "m1", purpose: "EXERCISE_MEDIA", status: "READY", contentType: "image/png", sizeBytes: 3 })),
  );
});
const render = () => renderWithProviders(<Routes><Route path="/admin/exercises/new" element={<CreateExercisePage />} /><Route path="/admin/exercises/:id" element={<p>Detail of the new one</p>} /></Routes>, { route: "/admin/exercises/new" });
const created = (status = 201) => server.use(http.post(`${BASE}/exercises`, async ({ request }) => {
  posts.push(await request.json());
  return status === 201 ? HttpResponse.json({ id: "e9", scope: "GYM", name: "Row", muscleGroup: "back", equipment: "cable" }, { status }) : HttpResponse.json({ code: "FORBIDDEN", title: "x", status }, { status });
}));

describe("CreateExercisePage", () => {
  it("lets the description reach the 2000 characters the API accepts", async () => {
    created();
    await render();

    expect(await screen.findByLabelText("Description")).toHaveAttribute("maxlength", "2000");
  });

  it("requires a name and sends nothing until there is one", async () => {
    created();
    await render();
    const actor = userEvent.setup();
    await actor.click(screen.getByRole("button", { name: "Create exercise" }));

    expect(await screen.findByText("Enter a name.")).toBeInTheDocument();
    expect(posts).toHaveLength(0);
  });

  it("creates a custom exercise with its media and opens it", async () => {
    created();
    await render();
    const actor = userEvent.setup();
    await actor.type(screen.getByLabelText("Name"), "Row");
    await actor.type(screen.getByLabelText("Description"), "Pull.");
    await actor.selectOptions(screen.getByLabelText("Muscle group"), "back");
    await actor.selectOptions(screen.getByLabelText("Equipment"), "cable");
    await actor.upload(screen.getByLabelText("Image or video"), new File([new Uint8Array([1, 2, 3])], "row.png", { type: "image/png" }));
    await waitFor(() => expect(screen.getByText("Media ready.")).toBeInTheDocument());
    await actor.click(screen.getByRole("button", { name: "Create exercise" }));

    expect(await screen.findByText("Detail of the new one")).toBeInTheDocument();
    expect(posts).toEqual([{ name: "Row", description: "Pull.", muscleGroup: "back", equipment: "cable", mediaId: "m1" }]);
  });

  it("blocks saving while the media upload is still running, then sends the new media id once it is ready", async () => {
    created();
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => { release = resolve; });
    server.use(http.put(STORAGE, async () => {
      await gate;
      return new HttpResponse(null, { status: 200, headers: CORS });
    }));
    const { container } = await render();
    const actor = userEvent.setup();
    await actor.type(screen.getByLabelText("Name"), "Row");
    await actor.upload(screen.getByLabelText("Image or video"), new File([new Uint8Array([1, 2, 3])], "row.png", { type: "image/png" }));

    await waitFor(() => expect(screen.getByRole("button", { name: "Create exercise" })).toBeDisabled());
    expect(screen.getByText("Wait for the upload to finish before saving.")).toBeInTheDocument();
    await actor.type(screen.getByLabelText("Name"), "{Enter}");
    fireEvent.submit(container.querySelector("form")!);
    await actor.click(screen.getByRole("button", { name: "Create exercise" }));
    expect(posts).toHaveLength(0);

    release();
    await waitFor(() => expect(screen.getByText("Media ready.")).toBeInTheDocument());
    expect(screen.queryByText("Wait for the upload to finish before saving.")).not.toBeInTheDocument();
    await actor.click(screen.getByRole("button", { name: "Create exercise" }));

    expect(await screen.findByText("Detail of the new one")).toBeInTheDocument();
    expect(posts).toEqual([{ name: "Row", muscleGroup: "chest", equipment: "barbell", mediaId: "m1" }]);
  });

  it("shows the mapped error and stays on the form", async () => {
    created(403);
    await render();
    const actor = userEvent.setup();
    await actor.type(screen.getByLabelText("Name"), "Row");
    await actor.click(screen.getByRole("button", { name: "Create exercise" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("You do not have access to this resource.");
    expect(screen.getByLabelText("Name")).toHaveValue("Row");
  });
});
