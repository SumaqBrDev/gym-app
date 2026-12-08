import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { Route, Routes } from "react-router";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { configureApi } from "../../../shared/api/mutator";
import { renderWithProviders } from "../../../test/renderWithProviders";
import { ExerciseDetailPage } from "./ExerciseDetailPage";
import { ExercisesPage } from "./ExercisesPage";

const BASE = "http://api.test";
const server = setupServer(http.get("https://cdn.test/*", () => new HttpResponse(null, { status: 200 })));
beforeAll(() => server.listen({ onUnhandledFrame: "bypass" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

const image = (position: number) => ({ position, mediaId: `m${position}`, url: `https://cdn.test/${position}.png?sig=1` });
const exercise = (overrides: Record<string, unknown> = {}) => ({ id: "e1", scope: "GYM", name: "Bench press", description: "Lie down.\n\nPress up.", muscleGroup: "chest", equipment: "barbell", mediaType: null, mediaUrl: null, images: [image(1), image(2)], ...overrides });
const show = (body: Record<string, unknown>) => server.use(http.get(`${BASE}/exercises/e1`, () => HttpResponse.json(body)));
const renderDetail = () => renderWithProviders(<Routes><Route path="/admin/exercises/:id" element={<ExerciseDetailPage />} /></Routes>, { route: "/admin/exercises/e1" });

describe("exercise images in the gym catalog", () => {
  it("shows the step 1 image as the thumbnail of each list row", async () => {
    server.use(http.get(`${BASE}/exercises`, () => HttpResponse.json({ items: [exercise(), exercise({ id: "e2", name: "Squat", images: [] })], total: 2, limit: 20, offset: 0 })));
    await renderWithProviders(<ExercisesPage />);

    const [first, second] = within(await screen.findByRole("list", { name: "Exercises" })).getAllByRole("listitem");
    expect(first!.querySelector("img")).toHaveAttribute("src", "https://cdn.test/1.png?sig=1");
    expect(second!.querySelector("img")).toBeNull();
  });

  it("shows the carousel and the description paragraphs in the detail", async () => {
    show(exercise());
    const { container } = await renderDetail();

    expect(await screen.findByRole("img", { name: "Bench press, step 1 of 2: Start" })).toBeInTheDocument();
    expect([...container.querySelectorAll("dd p")].map((p) => p.textContent)).toEqual(["Lie down.", "Press up."]);
  });

  it("hides the carousel when the exercise has no images", async () => {
    show(exercise({ images: [] }));
    await renderDetail();

    await screen.findByRole("heading", { name: "Bench press" });
    expect(screen.queryByRole("region", { name: "Bench press images" })).not.toBeInTheDocument();
  });

  it("lets the gym admin reorder the gallery of a custom exercise and saves it through the new endpoint", async () => {
    let body: unknown;
    let reads = 0;
    server.use(
      http.get(`${BASE}/exercises/e1`, () => { reads += 1; return HttpResponse.json(exercise()); }),
      http.put(`${BASE}/exercises/e1/images`, async ({ request }) => { body = await request.json(); return HttpResponse.json(exercise({ images: [image(2), image(1)] })); }),
    );
    const user = userEvent.setup();
    await renderDetail();

    await user.click(await screen.findByRole("button", { name: "Move image 1 down" }));
    const readsBefore = reads;
    await user.click(screen.getByRole("button", { name: "Save images" }));

    await waitFor(() => expect(body).toEqual({ mediaIds: ["m2", "m1"] }));
    await waitFor(() => expect(reads).toBeGreaterThan(readsBefore));
  });

  it("does not offer the gallery editor on a global exercise", async () => {
    show(exercise({ scope: "GLOBAL" }));
    await renderDetail();

    expect(await screen.findByRole("img", { name: /step 1 of 2/ })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Save images" })).not.toBeInTheDocument();
  });

  it("shows a translated error when the gallery cannot be saved", async () => {
    show(exercise());
    server.use(http.put(`${BASE}/exercises/e1/images`, () => HttpResponse.json({ code: "VALIDATION_FAILED", title: "x", status: 400 }, { status: 400 })));
    const user = userEvent.setup();
    await renderDetail();

    await user.click(await screen.findByRole("button", { name: "Remove image 1" }));
    await user.click(screen.getByRole("button", { name: "Save images" }));

    expect(await screen.findByRole("alert")).toBeInTheDocument();
  });

  it("clears a stale save error as soon as the draft changes", async () => {
    show(exercise());
    server.use(http.put(`${BASE}/exercises/e1/images`, () => HttpResponse.json({ code: "VALIDATION_FAILED", title: "x", status: 400 }, { status: 400 })));
    const user = userEvent.setup();
    await renderDetail();
    await user.click(await screen.findByRole("button", { name: "Remove image 1" }));
    await user.click(screen.getByRole("button", { name: "Save images" }));
    expect(await screen.findByRole("alert")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Move image 1 up" }));
    await user.click(screen.getByRole("button", { name: "Remove image 1" }));

    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it("sends the gallery once when Save is double-clicked", async () => {
    let puts = 0;
    show(exercise());
    server.use(http.put(`${BASE}/exercises/e1/images`, async () => { puts += 1; await new Promise((resolve) => setTimeout(resolve, 80)); return HttpResponse.json(exercise({ images: [image(2)] })); }));
    const user = userEvent.setup();
    await renderDetail();
    await user.click(await screen.findByRole("button", { name: "Remove image 1" }));

    await user.dblClick(screen.getByRole("button", { name: "Save images" }));

    await waitFor(() => expect(puts).toBe(1));
  });
});
