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
const patches: unknown[] = [];
beforeEach(() => {
  patches.length = 0;
  current = {
    id: "e1", muscleGroup: "chest", equipment: "barbell", mediaType: null, mediaUrl: null, archived: false,
    translations: { es: { name: "Press", description: "Empujar." }, en: { name: "Bench press", description: "Push." }, "pt-BR": { name: "Supino", description: "Empurrar." } },
  };
  server.use(
    http.get(`${BASE}/platform/exercises`, () => HttpResponse.json({ items: [current], total: 1, limit: 20, offset: 0 })),
    http.patch(`${BASE}/platform/exercises/e1`, async ({ request }) => {
      const body = (await request.json()) as Record<string, unknown>;
      patches.push(body);
      current = { ...current, ...body };
      return HttpResponse.json(current);
    }),
  );
});
const openEditor = async (actor: ReturnType<typeof userEvent.setup>) => {
  await actor.click(await screen.findByRole("button", { name: /Bench press/ }));
  await actor.click(screen.getByRole("button", { name: "Edit" }));
};

describe("editing a global exercise", () => {
  it("offers no edit for a retired exercise", async () => {
    current = { ...current, archived: true };
    await renderWithProviders(<PlatformExercisesPage />);
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: /Bench press/ }));

    expect(screen.queryByRole("button", { name: "Edit" })).not.toBeInTheDocument();
  });

  it("sends only the changed fields (all three translations when one changed) and shows the result", async () => {
    await renderWithProviders(<PlatformExercisesPage />);
    const actor = userEvent.setup();
    await openEditor(actor);
    const portuguese = screen.getByRole("group", { name: "Portuguese (Brazil)" });
    expect(within(portuguese).getByLabelText("Name")).toHaveValue("Supino");
    await actor.clear(within(portuguese).getByLabelText("Name"));
    await actor.type(within(portuguese).getByLabelText("Name"), "Supino reto");
    await actor.click(screen.getByRole("button", { name: "Save changes" }));

    await waitFor(() => expect(patches).toHaveLength(1));
    expect(patches[0]).toEqual({ translations: { es: { name: "Press", description: "Empujar." }, en: { name: "Bench press", description: "Push." }, "pt-BR": { name: "Supino reto", description: "Empurrar." } } });
    expect(await screen.findByRole("button", { name: /Bench press/ })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Save changes" })).not.toBeInTheDocument();
  });

  it("closes without a request when nothing changed", async () => {
    await renderWithProviders(<PlatformExercisesPage />);
    const actor = userEvent.setup();
    await openEditor(actor);
    await actor.click(screen.getByRole("button", { name: "Save changes" }));

    expect(screen.queryByRole("button", { name: "Save changes" })).not.toBeInTheDocument();
    expect(patches).toHaveLength(0);
  });

  it("does not offer to remove the media, only to replace it", async () => {
    current = { ...current, mediaType: "IMAGE", mediaUrl: "https://cdn.test/i.png" };
    await renderWithProviders(<PlatformExercisesPage />);
    const actor = userEvent.setup();
    await openEditor(actor);

    expect(screen.queryByRole("checkbox")).not.toBeInTheDocument();
    expect(screen.getByText(/cannot be removed, only replaced/)).toBeInTheDocument();
  });

  it("flags a change made elsewhere on a form with unsaved edits and keeps them until reload", async () => {
    const { queryClient } = await renderWithProviders(<PlatformExercisesPage />);
    const actor = userEvent.setup();
    await openEditor(actor);
    const english = screen.getByRole("group", { name: "English" });
    await actor.type(within(english).getByLabelText("Name"), "!");
    current = { ...current, equipment: "dumbbell" };
    await queryClient.invalidateQueries();

    expect(await screen.findByText(/updated elsewhere/)).toBeInTheDocument();
    expect(within(screen.getByRole("group", { name: "English" })).getByLabelText("Name")).toHaveValue("Bench press!");
    await actor.click(screen.getByRole("button", { name: "Reload" }));

    expect(screen.queryByText(/updated elsewhere/)).not.toBeInTheDocument();
    expect(within(screen.getByRole("group", { name: "English" })).getByLabelText("Name")).toHaveValue("Bench press");
    expect(screen.getByLabelText("Equipment")).toHaveValue("dumbbell");
  });

  it("saves over a change made elsewhere to another language without reverting it", async () => {
    const { queryClient } = await renderWithProviders(<PlatformExercisesPage />);
    const actor = userEvent.setup();
    await openEditor(actor);
    await actor.type(within(screen.getByRole("group", { name: "Spanish" })).getByLabelText("Name"), " plano");
    current = { ...current, translations: { es: { name: "Press", description: "Empujar." }, en: { name: "Flat bench", description: "Push hard." }, "pt-BR": { name: "Supino plano", description: "Empurrar." } } };
    await queryClient.invalidateQueries();
    await screen.findByText(/updated elsewhere/);
    await actor.click(screen.getByRole("button", { name: "Save changes" }));

    await waitFor(() => expect(patches).toHaveLength(1));
    expect(patches[0]).toEqual({ translations: { es: { name: "Press plano", description: "Empujar." }, en: { name: "Flat bench", description: "Push hard." }, "pt-BR": { name: "Supino plano", description: "Empurrar." } } });
  });

  it("keeps Save disabled while a language edited here was also changed elsewhere, until the form is reloaded", async () => {
    const { queryClient } = await renderWithProviders(<PlatformExercisesPage />);
    const actor = userEvent.setup();
    await openEditor(actor);
    await actor.type(within(screen.getByRole("group", { name: "Spanish" })).getByLabelText("Name"), " plano");
    current = { ...current, translations: { ...(current.translations as object), es: { name: "Press banca", description: "Empujar." } } };
    await queryClient.invalidateQueries();

    expect(await screen.findByText(/changed a language you also edited/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Save changes" })).toBeDisabled();
    await actor.click(screen.getByRole("button", { name: "Reload" }));

    expect(screen.getByRole("button", { name: "Save changes" })).toBeEnabled();
    expect(within(screen.getByRole("group", { name: "Spanish" })).getByLabelText("Name")).toHaveValue("Press banca");
    expect(patches).toHaveLength(0);
  });

  it("treats a replaced media as a change made elsewhere even though the signed URL carries a new signature", async () => {
    current = { ...current, mediaType: "IMAGE", mediaUrl: "https://cdn.test/a.png?sig=1" };
    const { queryClient } = await renderWithProviders(<PlatformExercisesPage />);
    const actor = userEvent.setup();
    await openEditor(actor);
    await actor.type(within(screen.getByRole("group", { name: "English" })).getByLabelText("Name"), "!");
    current = { ...current, mediaUrl: "https://cdn.test/a.png?sig=2" };
    await queryClient.invalidateQueries();
    await waitFor(() => expect(screen.getByRole("button", { name: "Save changes" })).toBeEnabled());
    expect(screen.queryByText(/updated elsewhere/)).not.toBeInTheDocument();

    current = { ...current, mediaUrl: "https://cdn.test/b.png?sig=3" };
    await queryClient.invalidateQueries();
    expect(await screen.findByText(/updated elsewhere/)).toBeInTheDocument();
  });
});
