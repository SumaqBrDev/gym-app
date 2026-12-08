import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { configureApi } from "../../../shared/api/mutator";
import { renderWithProviders } from "../../../test/renderWithProviders";
import { PlatformExercisesPage } from "./PlatformExercisesPage";

const BASE = "http://api.test";
const server = setupServer(http.get("https://cdn.test/*", () => new HttpResponse(null, { status: 200 })));
beforeAll(() => server.listen({ onUnhandledFrame: "bypass" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

const image = (position: number) => ({ position, mediaId: `m${position}`, url: `https://cdn.test/${position}.png?sig=1` });
const exercise = (overrides: Record<string, unknown> = {}) => ({
  id: "e1", muscleGroup: "chest", equipment: "barbell", mediaType: null, mediaUrl: null, archived: false, images: [image(1), image(2)],
  translations: {
    es: { name: "Press de banca", description: "Acuéstate.\n\nEmpuja." },
    en: { name: "Bench press", description: "Lie down.\n\nPress up." },
    "pt-BR": { name: "Supino", description: "Deite.\n\nEmpurre." },
  },
  ...overrides,
});
const list = (items: unknown[]) => server.use(http.get(`${BASE}/platform/exercises`, () => HttpResponse.json({ items, total: items.length, limit: 20, offset: 0 })));

describe("exercise images in the global catalog", () => {
  it("shows the step 1 image as the row thumbnail", async () => {
    list([exercise(), exercise({ id: "e2", images: [] })]);
    await renderWithProviders(<PlatformExercisesPage />);

    const [first, second] = within(await screen.findByRole("list", { name: "Exercises" })).getAllByRole("listitem");
    expect(first!.querySelector("img")).toHaveAttribute("src", "https://cdn.test/1.png?sig=1");
    expect(second!.querySelector("img")).toBeNull();
  });

  it("shows the carousel and the paragraphs when the row is opened", async () => {
    list([exercise()]);
    const user = userEvent.setup();
    const { container } = await renderWithProviders(<PlatformExercisesPage />);

    await user.click(await screen.findByRole("button", { name: /Bench press/ }));

    expect(screen.getByRole("img", { name: "Bench press, step 1 of 2: Start" })).toBeInTheDocument();
    expect([...container.querySelectorAll("dd p")].map((p) => p.textContent)).toContain("Press up.");
  });

  it("hides the carousel when there are no images", async () => {
    list([exercise({ images: [] })]);
    const user = userEvent.setup();
    await renderWithProviders(<PlatformExercisesPage />);

    await user.click(await screen.findByRole("button", { name: /Bench press/ }));

    expect(screen.queryByRole("region", { name: "Bench press images" })).not.toBeInTheDocument();
  });

  it("lets the superadmin remove an image and saves through the platform endpoint, then refreshes the list", async () => {
    let body: unknown;
    let reads = 0;
    server.use(
      http.get(`${BASE}/platform/exercises`, () => { reads += 1; return HttpResponse.json({ items: [exercise()], total: 1, limit: 20, offset: 0 }); }),
      http.put(`${BASE}/platform/exercises/e1/images`, async ({ request }) => { body = await request.json(); return HttpResponse.json(exercise({ images: [image(2)] })); }),
    );
    const user = userEvent.setup();
    await renderWithProviders(<PlatformExercisesPage />);
    await user.click(await screen.findByRole("button", { name: /Bench press/ }));

    await user.click(screen.getByRole("button", { name: "Remove image 1" }));
    const readsBefore = reads;
    await user.click(screen.getByRole("button", { name: "Save images" }));

    await waitFor(() => expect(body).toEqual({ mediaIds: ["m2"] }));
    await waitFor(() => expect(reads).toBeGreaterThan(readsBefore));
  });

  it("does not offer the gallery editor on a retired exercise", async () => {
    list([exercise({ archived: true })]);
    const user = userEvent.setup();
    await renderWithProviders(<PlatformExercisesPage />);

    await user.click(await screen.findByRole("button", { name: /Bench press/ }));

    expect(screen.getByRole("img", { name: /step 1 of 2/ })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Save images" })).not.toBeInTheDocument();
  });
});
