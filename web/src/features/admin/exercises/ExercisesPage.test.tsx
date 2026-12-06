import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { configureApi } from "../../../shared/api/mutator";
import { renderWithProviders } from "../../../test/renderWithProviders";
import { ExercisesPage } from "./ExercisesPage";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

const exercise = (n: number, scope = "GYM") => ({ id: `e${n}`, scope, name: `Exercise ${n}`, description: null, muscleGroup: "chest", equipment: "barbell", mediaType: null, mediaUrl: null });
const page = (items: unknown[], total = items.length, offset = 0) => HttpResponse.json({ items, total, limit: 20, offset });

function listReplies(reply: (params: URLSearchParams) => Response) {
  const requests: URLSearchParams[] = [];
  server.use(http.get(`${BASE}/exercises`, ({ request }) => {
    const params = new URL(request.url).searchParams;
    requests.push(params);
    return reply(params);
  }));
  return requests;
}

describe("ExercisesPage", () => {
  it("lists exercises with muscle group, equipment, a Global or Custom badge and a link to the detail", async () => {
    const requests = listReplies(() => page([exercise(1, "GLOBAL"), exercise(2)]));
    await renderWithProviders(<ExercisesPage />);

    const list = await screen.findByRole("list", { name: "Exercises" });
    const [first, second] = within(list).getAllByRole("listitem");
    expect(within(first!).getByRole("link", { name: /Exercise 1/ })).toHaveAttribute("href", "/admin/exercises/e1");
    expect(within(first!).getByText("Global")).toBeInTheDocument();
    expect(within(second!).getByText("Custom")).toBeInTheDocument();
    expect(within(second!).getByText("Chest · Barbell")).toBeInTheDocument();
    expect(requests[0]!.get("limit")).toBe("20");
    expect(requests[0]!.get("offset")).toBe("0");
  });

  it("links to the form that creates a custom exercise", async () => {
    listReplies(() => page([]));
    await renderWithProviders(<ExercisesPage />);

    expect(screen.getByRole("link", { name: "New exercise" })).toHaveAttribute("href", "/admin/exercises/new");
  });

  it("shows loading, then an empty state without filters", async () => {
    listReplies(() => page([]));
    await renderWithProviders(<ExercisesPage />);

    expect(screen.getByText("Loading...")).toBeInTheDocument();
    expect(await screen.findByText("No exercises yet.")).toBeInTheDocument();
  });

  it("filters by muscle group and equipment and searches with a debounce, back on the first page", async () => {
    const requests = listReplies(() => page([exercise(1)]));
    await renderWithProviders(<ExercisesPage />);
    const actor = userEvent.setup();
    await screen.findByRole("list", { name: "Exercises" });

    await actor.selectOptions(screen.getByLabelText("Muscle group"), "back");
    await waitFor(() => expect(requests.at(-1)!.get("muscleGroup")).toBe("back"));
    await actor.selectOptions(screen.getByLabelText("Equipment"), "cable");
    await waitFor(() => expect(requests.at(-1)!.get("equipment")).toBe("cable"));
    const before = requests.length;
    await actor.type(screen.getByLabelText("Search"), "row");

    await waitFor(() => expect(requests.at(-1)!.get("q")).toBe("row"));
    expect(requests.length).toBe(before + 1);
    expect(requests.at(-1)!.get("muscleGroup")).toBe("back");
  });

  it("explains an empty result of a filtered search differently", async () => {
    listReplies((params) => page(params.get("q") ? [] : [exercise(1)]));
    await renderWithProviders(<ExercisesPage />);
    const actor = userEvent.setup();
    await screen.findByRole("list", { name: "Exercises" });
    await actor.type(screen.getByLabelText("Search"), "zzz");

    expect(await screen.findByText("No exercises match your search.")).toBeInTheDocument();
  });

  it("pages with limit and offset and shows the total", async () => {
    const requests = listReplies((params) => page([exercise(Number(params.get("offset")) + 1)], 45, Number(params.get("offset"))));
    await renderWithProviders(<ExercisesPage />);
    const actor = userEvent.setup();
    await screen.findByText("Exercise 1");

    expect(screen.getByText("Showing 1-1 of 45")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Previous page" })).toBeDisabled();
    await actor.click(screen.getByRole("button", { name: "Next page" }));
    await screen.findByText("Exercise 21");
    expect(requests.at(-1)!.get("offset")).toBe("20");
  });

  it("falls back to the last page with rows when the current page comes back empty", async () => {
    const requests = listReplies((params) => {
      const offset = Number(params.get("offset"));
      return offset >= 20 ? page([], 20, offset) : page([exercise(offset + 1)], 45, offset);
    });
    await renderWithProviders(<ExercisesPage />);
    const actor = userEvent.setup();
    await screen.findByText("Exercise 1");
    await actor.click(screen.getByRole("button", { name: "Next page" }));

    await waitFor(() => expect(requests.at(-1)!.get("offset")).toBe("0"));
    expect(await screen.findByText("Exercise 1")).toBeInTheDocument();
  });

  it("shows the mapped error with a retry that refetches", async () => {
    let fail = true;
    listReplies(() => (fail ? HttpResponse.json({ code: "FORBIDDEN", title: "x", status: 403 }, { status: 403 }) : page([exercise(1)])));
    await renderWithProviders(<ExercisesPage />);
    const actor = userEvent.setup();

    expect(await screen.findByRole("alert")).toHaveTextContent("You do not have access");
    fail = false;
    await actor.click(screen.getByRole("button", { name: "Try again" }));
    expect(await screen.findByText("Exercise 1")).toBeInTheDocument();
  });
});
