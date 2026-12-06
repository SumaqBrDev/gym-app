import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { Route, Routes } from "react-router";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { configureApi } from "../../../shared/api/mutator";
import { renderWithProviders } from "../../../test/renderWithProviders";
import { CreateProgramPage } from "./CreateProgramPage";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

const CATALOG = [
  { id: "c1", scope: "GLOBAL", name: "Bench press", muscleGroup: "chest", equipment: "barbell" },
  { id: "c2", scope: "GYM", name: "Cable row", muscleGroup: "back", equipment: "cable" },
];
const posts: unknown[] = [];
const problem = (status: number, code: string) => HttpResponse.json({ type: "about:blank", title: "x", status, code }, { status, headers: { "Content-Type": "application/problem+json" } });

beforeEach(() => {
  posts.length = 0;
  server.use(http.get(`${BASE}/exercises`, ({ request }) => {
    const q = new URL(request.url).searchParams.get("q")?.toLowerCase() ?? "";
    const items = CATALOG.filter((exercise) => exercise.name.toLowerCase().includes(q));
    return HttpResponse.json({ items, total: items.length, limit: 20, offset: 0 });
  }));
});

const saved = (status = 201, code = "TOO_MANY_PROGRAMS") => server.use(http.post(`${BASE}/members/m1/programs`, async ({ request }) => {
  posts.push(await request.json());
  return status === 201 ? HttpResponse.json({ id: "p9", memberId: "m1", createdBy: "a1", source: "TRAINER", name: "x", daysPerWeek: 1, active: false, days: [] }, { status }) : problem(status, code);
}));
const render = () => renderWithProviders(
  <Routes>
    <Route path="/admin/members/:id/programs/new" element={<CreateProgramPage />} />
    <Route path="/admin/members/:id/programs/:programId" element={<p>View of the new program</p>} />
    <Route path="/admin/members/:id" element={<p>Member page</p>} />
  </Routes>,
  { route: "/admin/members/m1/programs/new" },
);

async function addDay(actor: ReturnType<typeof userEvent.setup>, weekday: string) {
  await actor.selectOptions(screen.getByLabelText("Weekday to add"), weekday);
  await actor.click(screen.getByRole("button", { name: "Add day" }));
}
async function addExercise(actor: ReturnType<typeof userEvent.setup>, day: string, search: string, name: string) {
  await actor.click(screen.getByRole("button", { name: `Add exercise to ${day}` }));
  await actor.type(screen.getByLabelText("Search exercises"), search);
  await actor.click(await screen.findByRole("button", { name: `Add ${name}` }));
}

describe("CreateProgramPage", () => {
  it("builds a program with two days, picks exercises by search and sends it ordered by weekday", async () => {
    saved();
    await render();
    const actor = userEvent.setup();
    await actor.type(screen.getByLabelText("Program name"), "Strength");
    await addDay(actor, "5");
    await addDay(actor, "1");
    await actor.type(screen.getByLabelText("Monday label"), "Push");
    await actor.type(screen.getByLabelText("Friday label"), "Pull");
    await addExercise(actor, "Monday", "bench", "Bench press");
    await addExercise(actor, "Friday", "cable", "Cable row");
    const sets = screen.getByLabelText("Sets for Bench press");
    await actor.clear(sets);
    await actor.type(sets, "4");
    await actor.click(screen.getByRole("button", { name: "Create program" }));

    expect(await screen.findByText("View of the new program")).toBeInTheDocument();
    expect(posts).toEqual([{
      name: "Strength", daysPerWeek: 2,
      days: [
        { weekday: 1, label: "Push", exercises: [{ exerciseId: "c1", sets: 4, reps: 10 }] },
        { weekday: 5, label: "Pull", exercises: [{ exerciseId: "c2", sets: 3, reps: 10 }] },
      ],
    }]);
  });

  it("offers only weekdays that are not in the program yet, Monday first", async () => {
    await render();
    const actor = userEvent.setup();
    await addDay(actor, "3");

    const options = within(screen.getByLabelText("Weekday to add")).getAllByRole("option").map((option) => option.textContent);
    expect(options).toEqual(["Monday", "Tuesday", "Thursday", "Friday", "Saturday", "Sunday"]);
  });

  it("shows a field error for each broken rule and sends nothing", async () => {
    saved();
    await render();
    const actor = userEvent.setup();
    await addDay(actor, "2");
    await actor.click(screen.getByRole("button", { name: "Create program" }));

    expect(await screen.findByText("Enter a program name.")).toBeInTheDocument();
    expect(screen.getByText("Enter a label for this day.")).toBeInTheDocument();
    expect(screen.getByText("Add at least one exercise to this day.")).toBeInTheDocument();
    expect(posts).toHaveLength(0);
    await addExercise(actor, "Tuesday", "bench", "Bench press");
    const reps = screen.getByLabelText("Reps for Bench press");
    await actor.clear(reps);
    await actor.type(reps, "101");
    await actor.click(screen.getByRole("button", { name: "Create program" }));
    expect(await screen.findByText("Reps must be a whole number from 1 to 100.")).toBeInTheDocument();
    expect(posts).toHaveLength(0);
  });

  it("reorders and removes exercises with buttons", async () => {
    await render();
    const actor = userEvent.setup();
    await addDay(actor, "1");
    await addExercise(actor, "Monday", "bench", "Bench press");
    await actor.click(screen.getByRole("button", { name: "Add exercise to Monday" }));
    await actor.clear(screen.getByLabelText("Search exercises"));
    await actor.type(screen.getByLabelText("Search exercises"), "cable");
    await actor.click(await screen.findByRole("button", { name: "Add Cable row" }));
    const names = () => screen.getAllByRole("listitem").map((item) => item.getAttribute("aria-label"));
    expect(names()).toEqual(["Bench press", "Cable row"]);

    await actor.click(screen.getByRole("button", { name: "Move Cable row up" }));
    expect(names()).toEqual(["Cable row", "Bench press"]);
    expect(screen.getByRole("button", { name: "Move Cable row up" })).toBeDisabled();
    await actor.click(screen.getByRole("button", { name: "Remove Cable row" }));
    expect(names()).toEqual(["Bench press"]);
  });

  it("removes a day, which makes its weekday available again", async () => {
    await render();
    const actor = userEvent.setup();
    await addDay(actor, "1");
    await actor.click(screen.getByRole("button", { name: "Remove Monday" }));

    expect(screen.queryByLabelText("Monday label")).not.toBeInTheDocument();
    expect(within(screen.getByLabelText("Weekday to add")).getByRole("option", { name: "Monday" })).toBeInTheDocument();
  });

  it("explains the program limit when the member has too many", async () => {
    saved(409);
    await render();
    const actor = userEvent.setup();
    await actor.type(screen.getByLabelText("Program name"), "Strength");
    await addDay(actor, "1");
    await actor.type(screen.getByLabelText("Monday label"), "Push");
    await addExercise(actor, "Monday", "bench", "Bench press");
    await actor.click(screen.getByRole("button", { name: "Create program" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("This member already has the maximum number of programs from trainers. Delete one first.");
  });

  it("asks the browser to confirm leaving while there are unsaved changes, and not before", async () => {
    await render();
    const attempt = () => {
      const event = new Event("beforeunload", { cancelable: true });
      window.dispatchEvent(event);
      return event.defaultPrevented;
    };
    expect(attempt()).toBe(false);

    await userEvent.setup().type(screen.getByLabelText("Program name"), "S");
    await waitFor(() => expect(attempt()).toBe(true));
    fireEvent.click(screen.getByRole("button", { name: "Cancel" }));
  });
});
