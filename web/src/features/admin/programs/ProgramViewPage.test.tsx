import { screen, within } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { Route, Routes } from "react-router";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { configureApi } from "../../../shared/api/mutator";
import { renderWithProviders } from "../../../test/renderWithProviders";
import { ProgramViewPage } from "./ProgramViewPage";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

const exercise = (id: string, name: string | null, removed = false, sets = 3, reps = 10) => ({ id, exerciseId: `c-${id}`, name, removed, sets, reps });
const program = (over: Record<string, unknown> = {}) => ({
  id: "p1", memberId: "m1", createdBy: "a1", source: "TRAINER", name: "Strength", daysPerWeek: 2, active: true,
  days: [
    { id: "d5", weekday: 5, label: "Pull", exercises: [exercise("x3", "Row")] },
    { id: "d1", weekday: 1, label: "Push", exercises: [exercise("x1", "Bench press", false, 4, 8), exercise("x2", "Old lift", true)] },
  ],
  ...over,
});
const serve = (body: Record<string, unknown>) => server.use(http.get(`${BASE}/members/m1/programs/p1`, () => HttpResponse.json(body)));
const render = () => renderWithProviders(<Routes><Route path="/admin/members/:id/programs/:programId" element={<ProgramViewPage />} /></Routes>, { route: "/admin/members/m1/programs/p1" });

describe("ProgramViewPage", () => {
  it("shows days Monday first with their exercises as sets x reps and marks retired exercises", async () => {
    serve(program());
    await render();

    expect(await screen.findByRole("heading", { name: "Strength", level: 1 })).toBeInTheDocument();
    const days = screen.getAllByRole("heading", { level: 2 }).map((heading) => heading.textContent);
    expect(days).toEqual(["Monday · Push", "Friday · Pull"]);
    const monday = screen.getAllByRole("list")[0]!;
    expect(within(monday).getByText("Bench press")).toBeInTheDocument();
    expect(within(monday).getByText("4 × 8")).toBeInTheDocument();
    const retired = within(monday).getAllByRole("listitem")[1]!;
    expect(retired).toHaveTextContent("Old lift");
    expect(retired).toHaveTextContent("Removed from the catalog");
    expect(screen.getByText("Active")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back to member" })).toHaveAttribute("href", "/admin/members/m1");
  });

  it("offers Edit on a program the staff assigned", async () => {
    serve(program());
    await render();

    expect(await screen.findByRole("link", { name: "Edit" })).toHaveAttribute("href", "/admin/members/m1/programs/p1/edit");
  });

  it("explains that a program the member made is read-only", async () => {
    serve(program({ source: "SELF", active: false }));
    await render();
    expect(await screen.findByRole("heading", { name: "Strength", level: 1 })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Edit" })).not.toBeInTheDocument();

    expect(await screen.findByText("The member made this program, so it cannot be changed here.")).toBeInTheDocument();
    expect(screen.queryByText("Active")).not.toBeInTheDocument();
  });

  it("shows the translated error when the program cannot be loaded", async () => {
    server.use(http.get(`${BASE}/members/m1/programs/p1`, () => HttpResponse.json({ type: "about:blank", title: "x", status: 404, code: "NOT_FOUND" }, { status: 404, headers: { "Content-Type": "application/problem+json" } })));
    await render();

    expect(await screen.findByRole("alert")).toHaveTextContent("We could not find what you were looking for.");
  });
});
