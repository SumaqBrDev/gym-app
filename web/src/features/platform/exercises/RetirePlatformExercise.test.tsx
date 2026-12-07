import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { configureApi } from "../../../shared/api/mutator";
import { renderWithProviders } from "../../../test/renderWithProviders";
import { PlatformExercisesPage } from "./PlatformExercisesPage";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

let current: Record<string, unknown>;
let retired = 0;
beforeEach(() => {
  retired = 0;
  current = {
    id: "e1", muscleGroup: "chest", equipment: "barbell", mediaType: null, mediaUrl: null, archived: false,
    translations: { es: { name: "Press", description: "Empujar." }, en: { name: "Bench press", description: "Push." }, "pt-BR": { name: "Supino", description: "Empurrar." } },
  };
  server.use(http.get(`${BASE}/platform/exercises`, () => HttpResponse.json({ items: [current], total: 1, limit: 20, offset: 0 })));
});
const openPreview = async (actor: ReturnType<typeof userEvent.setup>) => actor.click(await screen.findByRole("button", { name: /Bench press/ }));
const retireOk = () => server.use(http.delete(`${BASE}/platform/exercises/e1`, () => {
  retired += 1;
  current = { ...current, archived: true };
  return new HttpResponse(null, { status: 204 });
}));

describe("retiring a global exercise", () => {
  it("explains that gyms keep their history while the exercise leaves the catalog, and sends nothing on cancel", async () => {
    retireOk();
    await renderWithProviders(<PlatformExercisesPage />);
    const actor = userEvent.setup();
    await openPreview(actor);
    await actor.click(screen.getByRole("button", { name: "Retire" }));

    const dialog = screen.getByRole("dialog", { name: "Retire exercise" });
    expect(within(dialog).getByText(/Bench press/)).toHaveTextContent("gyms keep it in their history");
    await actor.click(within(dialog).getByRole("button", { name: "Cancel" }));

    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(retired).toBe(0);
  });

  it("retires after the confirmation and shows the Retired badge once the list refreshes", async () => {
    retireOk();
    await renderWithProviders(<PlatformExercisesPage />);
    const actor = userEvent.setup();
    await openPreview(actor);
    await actor.click(screen.getByRole("button", { name: "Retire" }));
    await actor.click(within(screen.getByRole("dialog")).getByRole("button", { name: "Retire exercise" }));

    await waitFor(() => expect(screen.getByText("Retired")).toBeInTheDocument());
    expect(retired).toBe(1);
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Retire" })).not.toBeInTheDocument();
  });

  it("shows the translated error and keeps the dialog open", async () => {
    server.use(http.delete(`${BASE}/platform/exercises/e1`, () => HttpResponse.json({ code: "NOT_FOUND", title: "x", status: 404 }, { status: 404 })));
    await renderWithProviders(<PlatformExercisesPage />);
    const actor = userEvent.setup();
    await openPreview(actor);
    await actor.click(screen.getByRole("button", { name: "Retire" }));
    await actor.click(within(screen.getByRole("dialog")).getByRole("button", { name: "Retire exercise" }));

    expect(await within(screen.getByRole("dialog")).findByRole("alert")).toBeInTheDocument();
  });

  it("offers no retire for an exercise that is already retired", async () => {
    current = { ...current, archived: true };
    await renderWithProviders(<PlatformExercisesPage />);
    const actor = userEvent.setup();
    await openPreview(actor);

    expect(screen.queryByRole("button", { name: "Retire" })).not.toBeInTheDocument();
  });
});
