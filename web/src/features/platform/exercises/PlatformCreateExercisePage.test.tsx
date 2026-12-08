import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { Route, Routes } from "react-router";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { configureApi } from "../../../shared/api/mutator";
import { renderWithProviders } from "../../../test/renderWithProviders";
import { PlatformCreateExercisePage } from "./PlatformCreateExercisePage";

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
const render = () => renderWithProviders(<Routes><Route path="/platform/exercises/new" element={<PlatformCreateExercisePage />} /><Route path="/platform/exercises" element={<p>Exercise list</p>} /></Routes>, { route: "/platform/exercises/new" });
const created = (status = 201) => server.use(http.post(`${BASE}/platform/exercises`, async ({ request }) => {
  posts.push(await request.json());
  return status === 201 ? HttpResponse.json({ id: "e9" }, { status }) : HttpResponse.json({ code: "FORBIDDEN", title: "x", status }, { status });
}));

const LANGUAGES = ["Spanish", "English", "Portuguese (Brazil)"];
async function fillAll(actor: ReturnType<typeof userEvent.setup>) {
  for (const language of LANGUAGES) {
    const group = screen.getByRole("group", { name: language });
    await actor.type(within(group).getByLabelText("Name"), `${language} name`);
    await actor.type(within(group).getByLabelText("Description"), `${language} text`);
  }
}

describe("PlatformCreateExercisePage", () => {
  it("lets every description reach the 2000 characters the API accepts", async () => {
    created();
    await render();

    for (const language of LANGUAGES) {
      expect(within(await screen.findByRole("group", { name: language })).getByLabelText("Description")).toHaveAttribute("maxlength", "2000");
    }
  });

  it("requires a name and a description in every language and sends nothing until they are there", async () => {
    created();
    await render();
    const actor = userEvent.setup();
    await actor.type(within(screen.getByRole("group", { name: "Spanish" })).getByLabelText("Name"), "Press");
    await actor.click(screen.getByRole("button", { name: "Create exercise" }));

    expect(await screen.findAllByText("Enter a name.")).toHaveLength(2);
    expect(screen.getAllByText("Enter a description.")).toHaveLength(3);
    expect(posts).toHaveLength(0);
  });

  it("creates a global exercise with its three translations and its media, then goes back to the list", async () => {
    created();
    await render();
    const actor = userEvent.setup();
    await fillAll(actor);
    await actor.selectOptions(screen.getByLabelText("Muscle group"), "back");
    await actor.selectOptions(screen.getByLabelText("Equipment"), "cable");
    await actor.upload(screen.getByLabelText("Image or video"), new File([new Uint8Array([1, 2, 3])], "row.png", { type: "image/png" }));
    await waitFor(() => expect(screen.getByText("Media ready.")).toBeInTheDocument());
    await actor.click(screen.getByRole("button", { name: "Create exercise" }));

    expect(await screen.findByText("Exercise list")).toBeInTheDocument();
    expect(posts).toEqual([{
      translations: {
        es: { name: "Spanish name", description: "Spanish text" },
        en: { name: "English name", description: "English text" },
        "pt-BR": { name: "Portuguese (Brazil) name", description: "Portuguese (Brazil) text" },
      },
      muscleGroup: "back",
      equipment: "cable",
      mediaId: "m1",
    }]);
  });

  it("blocks saving while the media upload is still running", async () => {
    created();
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => { release = resolve; });
    server.use(http.put(STORAGE, async () => {
      await gate;
      return new HttpResponse(null, { status: 200, headers: CORS });
    }));
    const { container } = await render();
    const actor = userEvent.setup();
    await fillAll(actor);
    await actor.upload(screen.getByLabelText("Image or video"), new File([new Uint8Array([1, 2, 3])], "row.png", { type: "image/png" }));

    await waitFor(() => expect(screen.getByRole("button", { name: "Create exercise" })).toBeDisabled());
    expect(screen.getByText("Wait for the upload to finish before saving.")).toBeInTheDocument();
    fireEvent.submit(container.querySelector("form")!);
    expect(posts).toHaveLength(0);

    release();
    await waitFor(() => expect(screen.getByRole("button", { name: "Create exercise" })).toBeEnabled());
    await actor.click(screen.getByRole("button", { name: "Create exercise" }));
    await screen.findByText("Exercise list");
    expect(posts).toEqual([expect.objectContaining({ mediaId: "m1" })]);
  });

  it("shows the translated error of a failed creation and keeps the form", async () => {
    created(403);
    await render();
    const actor = userEvent.setup();
    await fillAll(actor);
    await actor.click(screen.getByRole("button", { name: "Create exercise" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("You do not have access");
    expect(within(screen.getByRole("group", { name: "English" })).getByLabelText("Name")).toHaveValue("English name");
  });
});
