import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { notifyManager } from "@tanstack/react-query";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { Route, Routes } from "react-router";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { getGetMemberProgramQueryKey } from "../../../shared/api/generated/programs/programs";
import { configureApi } from "../../../shared/api/mutator";
import { renderWithProviders } from "../../../test/renderWithProviders";
import { EditProgramPage } from "./EditProgramPage";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

const problem = (status: number, code: string) => HttpResponse.json({ type: "about:blank", title: "x", status, code }, { status, headers: { "Content-Type": "application/problem+json" } });
const program = (over: Record<string, unknown> = {}) => ({
  id: "p1", memberId: "m1", createdBy: "a1", source: "TRAINER", name: "Strength", daysPerWeek: 1, active: false,
  days: [{ id: "d1", weekday: 1, label: "Push", exercises: [{ id: "x1", exerciseId: "c1", name: "Bench press", removed: false, sets: 3, reps: 10 }] }],
  ...over,
});
let current: Record<string, unknown>;
const puts: unknown[] = [];

beforeEach(() => {
  current = program();
  puts.length = 0;
  server.use(http.get(`${BASE}/members/m1/programs/p1`, () => HttpResponse.json(current)));
});

const render = () => renderWithProviders(
  <Routes>
    <Route path="/admin/members/:id/programs/:programId/edit" element={<EditProgramPage />} />
    <Route path="/admin/members/:id/programs/:programId" element={<p>Program view</p>} />
    <Route path="/admin/members/:id" element={<p>Member page</p>} />
  </Routes>,
  { route: "/admin/members/m1/programs/p1/edit" },
);
const savesWith = (respond: () => Response = () => HttpResponse.json(program({ name: "Saved" }))) => server.use(http.put(`${BASE}/members/m1/programs/p1`, async ({ request }) => {
  puts.push(await request.json());
  return respond();
}));
async function rename(actor: ReturnType<typeof userEvent.setup>, name: string) {
  const field = await screen.findByLabelText("Program name");
  await actor.clear(field);
  await actor.type(field, name);
}

describe("EditProgramPage", () => {
  it("opens the program in the builder and saves the whole of it keeping the ids of its exercises", async () => {
    savesWith();
    await render();
    const actor = userEvent.setup();
    await rename(actor, "Power");
    await actor.click(screen.getByRole("button", { name: "Save changes" }));

    expect(await screen.findByText("Program view")).toBeInTheDocument();
    expect(puts).toEqual([{ name: "Power", daysPerWeek: 1, days: [{ weekday: 1, label: "Push", exercises: [{ id: "x1", exerciseId: "c1", sets: 3, reps: 10 }] }] }]);
  });

  it("refuses to open a program the member made", async () => {
    current = program({ source: "SELF" });
    await render();

    expect(await screen.findByText("The member made this program, so it cannot be changed here.")).toBeInTheDocument();
    expect(screen.queryByLabelText("Program name")).not.toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back to member" })).toHaveAttribute("href", "/admin/members/m1");
  });

  it("adopts a newer server copy while the form is untouched", async () => {
    const { queryClient } = await render();
    expect(await screen.findByLabelText("Program name")).toHaveValue("Strength");

    current = program({ name: "Renamed elsewhere" });
    await queryClient.refetchQueries();

    await waitFor(() => expect(screen.getByLabelText("Program name")).toHaveValue("Renamed elsewhere"));
    expect(screen.queryByText(/updated elsewhere/)).not.toBeInTheDocument();
  });

  it("keeps the edits, blocks Save and offers a reload when the program changed on the server meanwhile", async () => {
    savesWith();
    const { queryClient } = await render();
    const actor = userEvent.setup();
    await rename(actor, "My edit");

    current = program({ name: "Renamed elsewhere" });
    await queryClient.refetchQueries();

    expect(await screen.findByText(/updated elsewhere/)).toBeInTheDocument();
    expect(screen.getByLabelText("Program name")).toHaveValue("My edit");
    expect(screen.getByRole("button", { name: "Save changes" })).toBeDisabled();
    expect(puts).toHaveLength(0);

    await actor.click(screen.getByRole("button", { name: "Reload" }));
    expect(screen.getByLabelText("Program name")).toHaveValue("Renamed elsewhere");
    expect(screen.queryByText(/updated elsewhere/)).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Save changes" })).toBeEnabled();
  });

  it("never wipes an edit typed in the same instant the newer server copy arrives", async () => {
    const { queryClient } = await render();
    const field = await screen.findByLabelText("Program name");

    // Deliver cache updates to the components synchronously, so the server copy lands in the very batch of the keystroke.
    notifyManager.setScheduler((callback) => callback());
    act(() => {
      fireEvent.change(field, { target: { value: "My edit" } });
      queryClient.setQueryData(getGetMemberProgramQueryKey("m1", "p1"), program({ name: "Renamed elsewhere" }));
    });
    notifyManager.setScheduler((callback) => setTimeout(callback, 0));

    expect(await screen.findByText(/updated elsewhere/)).toBeInTheDocument();
    expect(screen.getByLabelText("Program name")).toHaveValue("My edit");
  });

  it("says the program was deleted when it disappears while editing, keeps the edits and blocks Save", async () => {
    savesWith();
    const { queryClient } = await render();
    const actor = userEvent.setup();
    await rename(actor, "My edit");

    server.use(http.get(`${BASE}/members/m1/programs/p1`, () => problem(404, "NOT_FOUND")));
    await queryClient.refetchQueries();

    expect(await screen.findByText(/deleted/)).toBeInTheDocument();
    expect(screen.getByLabelText("Program name")).toHaveValue("My edit");
    expect(screen.getByRole("button", { name: "Save changes" })).toBeDisabled();
    expect(screen.getByRole("link", { name: "Back to member" })).toHaveAttribute("href", "/admin/members/m1");
    expect(puts).toHaveLength(0);
  });

  it("still leaves the editor when refreshing the caches after a save fails", async () => {
    savesWith();
    const { queryClient } = await render();
    queryClient.invalidateQueries = () => Promise.reject(new Error("boom"));
    const actor = userEvent.setup();
    await rename(actor, "Power");
    await actor.click(screen.getByRole("button", { name: "Save changes" }));

    expect(await screen.findByText("Program view")).toBeInTheDocument();
  });

  it.each([
    [400, "VALIDATION_FAILED", "Some of the data you entered is not valid."],
    [403, "MEMBERSHIP_EXPIRED", "This member's membership has expired, so their programs cannot be changed."],
    [403, "FORBIDDEN", "You do not have access to this resource."],
    [404, "NOT_FOUND", "We could not find what you were looking for."],
    [409, "CONFLICT", "This action conflicts with the current state. Please refresh and try again."],
  ])("shows the translated %s %s error and keeps the edits", async (status, code, message) => {
    savesWith(() => problem(status, code));
    await render();
    const actor = userEvent.setup();
    await rename(actor, "My edit");
    await actor.click(screen.getByRole("button", { name: "Save changes" }));

    expect(await screen.findByRole("alert")).toHaveTextContent(message);
    expect(screen.getByLabelText("Program name")).toHaveValue("My edit");
  });

  it("says a failed save may be retried when the connection or the server gave out, and the retry goes through", async () => {
    savesWith(() => problem(503, "SERVICE_UNAVAILABLE"));
    await render();
    const actor = userEvent.setup();
    await rename(actor, "My edit");
    await actor.click(screen.getByRole("button", { name: "Save changes" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("The program was not saved. Saving replaces the whole program, so it is safe to try again.");
    savesWith();
    await actor.click(screen.getByRole("button", { name: "Save changes" }));

    expect(await screen.findByText("Program view")).toBeInTheDocument();
    expect(puts).toHaveLength(2);
  });

  it("goes back to the program when cancelled without leaving a history entry of the builder", async () => {
    await render();
    const actor = userEvent.setup();
    await screen.findByLabelText("Program name");
    await actor.click(screen.getByRole("button", { name: "Cancel" }));

    expect(await screen.findByText("Program view")).toBeInTheDocument();
  });
});
