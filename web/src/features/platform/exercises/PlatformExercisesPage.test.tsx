import { screen, within } from "@testing-library/react";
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

const translations = (n: number) => ({
  es: { name: `Ejercicio ${n}`, description: `Descripcion ${n}` },
  en: { name: `Exercise ${n}`, description: `Description ${n}` },
  "pt-BR": { name: `Exercicio ${n}`, description: `Descricao ${n}` },
});
const exercise = (n: number, archived = false) => ({ id: `e${n}`, muscleGroup: "chest", equipment: "barbell", mediaType: null, mediaUrl: null, archived, translations: translations(n) });
const page = (items: unknown[], total = items.length, offset = 0) => HttpResponse.json({ items, total, limit: 20, offset });

function listReplies(reply: (params: URLSearchParams) => Response) {
  const requests: URLSearchParams[] = [];
  server.use(http.get(`${BASE}/platform/exercises`, ({ request }) => {
    const params = new URL(request.url).searchParams;
    requests.push(params);
    return reply(params);
  }));
  return requests;
}

describe("PlatformExercisesPage", () => {
  it("lists the exercises in the current language with muscle group, equipment and a Retired badge", async () => {
    const requests = listReplies(() => page([exercise(1), exercise(2, true)]));
    await renderWithProviders(<PlatformExercisesPage />);

    const list = await screen.findByRole("list", { name: "Exercises" });
    const [first, second] = within(list).getAllByRole("listitem");
    expect(within(first!).getByText("Exercise 1")).toBeInTheDocument();
    expect(within(first!).getByText("Chest · Barbell")).toBeInTheDocument();
    expect(within(first!).queryByText("Retired")).not.toBeInTheDocument();
    expect(within(second!).getByText("Retired")).toBeInTheDocument();
    expect(requests[0]!.get("limit")).toBe("20");
    expect(requests[0]!.get("offset")).toBe("0");
  });

  it("shows the name in the language of the session", async () => {
    listReplies(() => page([exercise(1)]));
    await renderWithProviders(<PlatformExercisesPage />, { language: "pt-BR" });

    expect(await screen.findByText("Exercicio 1")).toBeInTheDocument();
  });

  it("links to the form that creates a global exercise", async () => {
    listReplies(() => page([]));
    await renderWithProviders(<PlatformExercisesPage />);

    expect(screen.getByRole("link", { name: "New exercise" })).toHaveAttribute("href", "/platform/exercises/new");
  });

  it("shows loading, then an empty state", async () => {
    listReplies(() => page([]));
    await renderWithProviders(<PlatformExercisesPage />);

    expect(screen.getByText("Loading...")).toBeInTheDocument();
    expect(await screen.findByText("No exercises yet.")).toBeInTheDocument();
  });

  it("shows a translated error and retries", async () => {
    let calls = 0;
    listReplies(() => {
      calls += 1;
      return calls === 1 ? HttpResponse.json({ code: "FORBIDDEN", title: "x", status: 403 }, { status: 403 }) : page([exercise(1)]);
    });
    await renderWithProviders(<PlatformExercisesPage />);
    const actor = userEvent.setup();

    expect(await screen.findByRole("alert")).toHaveTextContent("You do not have access");
    await actor.click(screen.getByRole("button", { name: "Try again" }));
    expect(await screen.findByText("Exercise 1")).toBeInTheDocument();
  });

  it("pages through the list", async () => {
    const requests = listReplies((params) => (params.get("offset") === "20" ? page([exercise(21)], 21, 20) : page(Array.from({ length: 20 }, (_, i) => exercise(i + 1)), 21)));
    await renderWithProviders(<PlatformExercisesPage />);
    const actor = userEvent.setup();

    expect(await screen.findByText("Showing 1-20 of 21")).toBeInTheDocument();
    await actor.click(screen.getByRole("button", { name: "Next page" }));

    expect(await screen.findByText("Exercise 21")).toBeInTheDocument();
    expect(requests.at(-1)!.get("offset")).toBe("20");
    expect(screen.getByRole("button", { name: "Next page" })).toBeDisabled();
  });

  it("keeps the pager when the page you are on turns out empty, so you can go back", async () => {
    const requests = listReplies((params) => (params.get("offset") === "20" ? page([], 20, 20) : page(Array.from({ length: 20 }, (_, i) => exercise(i + 1)), 21)));
    await renderWithProviders(<PlatformExercisesPage />);
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Next page" }));

    expect(await screen.findByText("No exercises yet.")).toBeInTheDocument();
    await actor.click(screen.getByRole("button", { name: "Previous page" }));
    expect(await screen.findByRole("list", { name: "Exercises" })).toBeInTheDocument();
    expect(requests.at(-1)!.get("offset")).toBe("0");
  });

  it("opens a preview with the media and the description in the three languages", async () => {
    listReplies(() => page([{ ...exercise(1), mediaType: "IMAGE", mediaUrl: "https://cdn.test/i.png" }]));
    await renderWithProviders(<PlatformExercisesPage />);
    const actor = userEvent.setup();

    await actor.click(await screen.findByRole("button", { name: /Exercise 1/ }));

    expect(screen.getByRole("img", { name: "Exercise 1" })).toHaveAttribute("src", "https://cdn.test/i.png");
    expect(screen.getByText("Descripcion 1")).toBeInTheDocument();
    expect(screen.getByText("Description 1")).toBeInTheDocument();
    expect(screen.getByText("Descricao 1")).toBeInTheDocument();
  });
});
