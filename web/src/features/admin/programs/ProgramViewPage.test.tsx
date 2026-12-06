import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { Route, Routes } from "react-router";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { getListMemberProgramsQueryKey } from "../../../shared/api/generated/programs/programs";
import { configureApi } from "../../../shared/api/mutator";
import { renderWithProviders } from "../../../test/renderWithProviders";
import { ProgramViewPage } from "./ProgramViewPage";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => {
  deletes.length = 0;
  configureApi({ baseUrl: BASE, getToken: async () => "tok" });
});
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
const render = () => renderWithProviders(
  <Routes>
    <Route path="/admin/members/:id/programs/:programId" element={<ProgramViewPage />} />
    <Route path="/admin/members/:id" element={<p>Member page</p>} />
  </Routes>,
  { route: "/admin/members/m1/programs/p1" },
);
const problem = (status: number, code: string) => HttpResponse.json({ type: "about:blank", title: "x", status, code }, { status, headers: { "Content-Type": "application/problem+json" } });
const deletes: string[] = [];
const removable = (respond: () => Response = () => new HttpResponse(null, { status: 204 })) => server.use(http.delete(`${BASE}/members/m1/programs/p1`, () => {
  deletes.push("p1");
  return respond();
}));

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

describe("ProgramViewPage delete", () => {
  it("offers Delete only on a program the staff assigned", async () => {
    serve(program({ source: "SELF", active: false }));
    await render();
    await screen.findByRole("heading", { name: "Strength", level: 1 });

    expect(screen.queryByRole("button", { name: "Delete program" })).not.toBeInTheDocument();
  });

  it("asks first, deletes, refreshes the member's programs and returns to the member", async () => {
    serve(program({ active: false }));
    removable();
    const { queryClient } = await render();
    queryClient.setQueryData(getListMemberProgramsQueryKey("m1"), { items: [], total: 0, limit: 20, offset: 0 });
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Delete program" }));

    const dialog = screen.getByRole("dialog");
    expect(within(dialog).getByText(/Strength/)).toBeInTheDocument();
    expect(within(dialog).queryByText(/no active program/)).not.toBeInTheDocument();
    expect(deletes).toHaveLength(0);
    await actor.click(within(dialog).getByRole("button", { name: "Delete" }));

    expect(await screen.findByText("Member page")).toBeInTheDocument();
    expect(deletes).toEqual(["p1"]);
    expect(queryClient.getQueryState(getListMemberProgramsQueryKey("m1"))?.isInvalidated).toBe(true);
  });

  it("never flashes the not-found error of the deleted program while leaving the view", async () => {
    let deleted = false;
    server.use(http.get(`${BASE}/members/m1/programs/p1`, () => (deleted ? problem(404, "NOT_FOUND") : HttpResponse.json(program({ active: false })))));
    removable(() => {
      deleted = true;
      return new HttpResponse(null, { status: 204 });
    });
    await render();
    let flashed = false;
    const watcher = new MutationObserver(() => {
      if (document.body.textContent?.includes("We could not find what you were looking for.")) flashed = true;
    });
    watcher.observe(document.body, { childList: true, subtree: true, characterData: true });
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Delete program" }));
    await actor.click(within(screen.getByRole("dialog")).getByRole("button", { name: "Delete" }));

    expect(await screen.findByText("Member page")).toBeInTheDocument();
    await new Promise((resolve) => setTimeout(resolve, 50));
    watcher.disconnect();
    expect(flashed).toBe(false);
  });

  it("warns that deleting the member's active program leaves them without one", async () => {
    serve(program({ active: true }));
    await render();
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Delete program" }));

    expect(within(screen.getByRole("dialog")).getByText(/The member follows this program, so they will have no active program/)).toBeInTheDocument();
  });

  it("keeps the program and says nothing was deleted when the cancel button is used", async () => {
    serve(program());
    removable();
    await render();
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Delete program" }));
    await actor.click(within(screen.getByRole("dialog")).getByRole("button", { name: "Cancel" }));

    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(deletes).toHaveLength(0);
  });

  it("says the program was already deleted on 404", async () => {
    serve(program());
    removable(() => problem(404, "NOT_FOUND"));
    await render();
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Delete program" }));
    await actor.click(within(screen.getByRole("dialog")).getByRole("button", { name: "Delete" }));

    await waitFor(() => expect(within(screen.getByRole("dialog")).getByRole("alert")).toHaveTextContent("This program was already deleted."));
  });

  it("shows the translated error and stays when the delete is refused", async () => {
    serve(program());
    removable(() => problem(403, "MEMBERSHIP_EXPIRED"));
    await render();
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Delete program" }));
    await actor.click(within(screen.getByRole("dialog")).getByRole("button", { name: "Delete" }));

    expect(await within(screen.getByRole("dialog")).findByRole("alert")).toHaveTextContent("This member's membership has expired");
  });
});
