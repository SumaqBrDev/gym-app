import { fireEvent, screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { Route, Routes } from "react-router";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { configureApi } from "../../../shared/api/mutator";
import { renderWithProviders } from "../../../test/renderWithProviders";
import { ExerciseDetailPage } from "./ExerciseDetailPage";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

const exercise = (overrides: Record<string, unknown> = {}) => ({ id: "e1", scope: "GYM", name: "Bench press", description: "Lie down and press.", muscleGroup: "chest", equipment: "barbell", mediaType: null, mediaUrl: null, ...overrides });
const show = (body: Record<string, unknown>) => server.use(http.get(`${BASE}/exercises/e1`, () => HttpResponse.json(body)));
const render = () => renderWithProviders(<Routes><Route path="/admin/exercises/:id" element={<ExerciseDetailPage />} /></Routes>, { route: "/admin/exercises/e1" });

describe("ExerciseDetailPage", () => {
  it("shows the name, description, muscle group, equipment and origin", async () => {
    show(exercise());
    await render();

    expect(await screen.findByRole("heading", { name: "Bench press" })).toBeInTheDocument();
    expect(screen.getByText("Lie down and press.")).toBeInTheDocument();
    expect(screen.getByText("Chest")).toBeInTheDocument();
    expect(screen.getByText("Barbell")).toBeInTheDocument();
    expect(screen.getByText("Custom")).toBeInTheDocument();
    expect(screen.getByText("No media.")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back to exercises" })).toHaveAttribute("href", "/admin/exercises");
  });

  it("previews a video with controls and metadata preloading", async () => {
    show(exercise({ mediaType: "VIDEO", mediaUrl: "https://cdn.test/v.mp4?sig=1" }));
    const { container } = await render();
    await screen.findByRole("heading", { name: "Bench press" });

    const video = container.querySelector("video")!;
    expect(video).toHaveAttribute("src", "https://cdn.test/v.mp4?sig=1");
    expect(video).toHaveAttribute("controls");
    expect(video).toHaveAttribute("preload", "metadata");
    expect(video).toHaveAccessibleDescription("This video has no captions.");
  });

  it.each(["IMAGE", "ANIMATION"])("previews %s media as an image", async (mediaType) => {
    show(exercise({ mediaType, mediaUrl: "https://cdn.test/i.gif" }));
    await render();

    expect(await screen.findByRole("img", { name: "Bench press" })).toHaveAttribute("src", "https://cdn.test/i.gif");
  });

  it("refetches once when the signed media URL stops loading, and shows the fresh one", async () => {
    let calls = 0;
    server.use(http.get(`${BASE}/exercises/e1`, () => {
      calls += 1;
      return HttpResponse.json(exercise({ mediaType: "IMAGE", mediaUrl: `https://cdn.test/i.png?sig=${calls}` }));
    }));
    await render();
    const img = await screen.findByRole("img", { name: "Bench press" });
    expect(img).toHaveAttribute("src", "https://cdn.test/i.png?sig=1");

    fireEvent.error(img);
    await waitFor(() => expect(screen.getByRole("img", { name: "Bench press" })).toHaveAttribute("src", "https://cdn.test/i.png?sig=2"));
    // The fresh URL fails too: the media is really gone, so no further refetch may follow.
    fireEvent.error(screen.getByRole("img", { name: "Bench press" }));
    fireEvent.error(screen.getByRole("img", { name: "Bench press" }));
    await new Promise((resolve) => setTimeout(resolve, 100));
    expect(calls).toBe(2);
  });

  it("retries again after the media loaded, since a later expiry is a new failure", async () => {
    let calls = 0;
    server.use(http.get(`${BASE}/exercises/e1`, () => {
      calls += 1;
      return HttpResponse.json(exercise({ mediaType: "IMAGE", mediaUrl: `https://cdn.test/i.png?sig=${calls}` }));
    }));
    await render();
    fireEvent.error(await screen.findByRole("img", { name: "Bench press" }));
    await waitFor(() => expect(screen.getByRole("img", { name: "Bench press" })).toHaveAttribute("src", "https://cdn.test/i.png?sig=2"));
    fireEvent.load(screen.getByRole("img", { name: "Bench press" }));
    fireEvent.error(screen.getByRole("img", { name: "Bench press" }));

    await waitFor(() => expect(calls).toBe(3));
  });

  it("marks a global exercise as read-only", async () => {
    show(exercise({ scope: "GLOBAL" }));
    await render();

    expect(await screen.findByText("Global")).toBeInTheDocument();
    expect(screen.getByText("This exercise belongs to the shared catalog and cannot be changed.")).toBeInTheDocument();
  });

  it("shows the mapped error when the exercise is not found", async () => {
    server.use(http.get(`${BASE}/exercises/e1`, () => HttpResponse.json({ code: "NOT_FOUND", title: "x", status: 404 }, { status: 404 })));
    await render();

    expect(await screen.findByRole("alert")).toHaveTextContent("We could not find what you were looking for.");
  });
});
