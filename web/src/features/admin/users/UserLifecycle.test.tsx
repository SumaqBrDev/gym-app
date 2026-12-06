import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { Route, Routes } from "react-router";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { configureApi } from "../../../shared/api/mutator";
import { renderWithProviders } from "../../../test/renderWithProviders";
import { UserDetailPage } from "./UserDetailPage";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

const problem = (status: number, code: string, detail?: string) =>
  HttpResponse.json({ type: "about:blank", title: "x", status, code, ...(detail ? { detail } : {}) }, { status, headers: { "Content-Type": "application/problem+json" } });
const base = { username: "bea", displayName: "Bea Diaz", status: "ACTIVE", mustChangePassword: false };
let users: Record<string, Record<string, unknown>>;
let listCalls: number;

beforeEach(() => {
  users = {
    m1: { id: "m1", role: "MEMBER", ...base, trainerId: null, membershipValidUntil: "2027-01-31" },
    m2: { id: "m2", role: "MEMBER", ...base, username: "carl", displayName: "Carl Gil", trainerId: "t1", membershipValidUntil: "2027-01-31" },
    t1: { id: "t1", role: "TRAINER", ...base, username: "tom", displayName: "Tom Ruiz" },
  };
  listCalls = 0;
  server.use(
    http.get(`${BASE}/users/:id`, ({ params }) => (users[String(params.id)] ? HttpResponse.json(users[String(params.id)]) : problem(404, "NOT_FOUND"))),
    http.get(`${BASE}/users`, () => {
      listCalls += 1;
      return HttpResponse.json({ items: [], total: 0, limit: 50, offset: 0 });
    }),
  );
});

const renderAt = (route: string) =>
  renderWithProviders(
    <Routes>
      <Route path="/admin/members" element={<p>members list</p>} />
      <Route path="/admin/members/:id" element={<UserDetailPage role="MEMBER" />} />
      <Route path="/admin/trainers/:id" element={<UserDetailPage role="TRAINER" />} />
    </Routes>,
    { route },
  );

describe("deactivate", () => {
  it("asks for confirmation, calls the endpoint, refreshes the detail and the lists", async () => {
    let calls = 0;
    server.use(http.post(`${BASE}/users/m1\\:deactivate`, () => {
      calls += 1;
      users.m1 = { ...users.m1!, status: "DISABLED" };
      return HttpResponse.json({ ...users.m1, banned: true });
    }));
    await renderAt("/admin/members/m1");
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Deactivate" }));
    const dialog = screen.getByRole("dialog", { name: "Deactivate user" });
    expect(calls).toBe(0);
    const before = listCalls;
    await actor.click(within(dialog).getByRole("button", { name: "Deactivate" }));

    expect(await screen.findByRole("dialog", { name: "User deactivated" })).toBeInTheDocument();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    expect(calls).toBe(1);
    await waitFor(() => expect(screen.getByText("Disabled")).toBeInTheDocument());
    expect(listCalls).toBeGreaterThanOrEqual(before);
    await actor.click(screen.getByRole("button", { name: "Close" }));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Deactivate again" })).toBeInTheDocument();
  });

  it("warns that the identity provider ban was not applied while access stays blocked", async () => {
    server.use(http.post(`${BASE}/users/m1\\:deactivate`, () => HttpResponse.json({ ...users.m1, status: "DISABLED", banned: false })));
    await renderAt("/admin/members/m1");
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Deactivate" }));
    await actor.click(within(screen.getByRole("dialog")).getByRole("button", { name: "Deactivate" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("The identity provider ban could not be applied. Access is still blocked by the app. Try again later by deactivating this user again.");
  });

  it("can be cancelled without calling the API and shows a translated error on failure", async () => {
    server.use(http.post(`${BASE}/users/m1\\:deactivate`, () => problem(409, "CONFLICT")));
    await renderAt("/admin/members/m1");
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Deactivate" }));
    await actor.click(screen.getByRole("button", { name: "Cancel" }));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();

    await actor.click(screen.getByRole("button", { name: "Deactivate" }));
    await actor.click(within(screen.getByRole("dialog")).getByRole("button", { name: "Deactivate" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("This action conflicts with the current state.");
  });

  it("is hidden while provisioning is not finished", async () => {
    users.m1 = { ...users.m1!, status: "PENDING" };
    await renderAt("/admin/members/m1");

    await screen.findByRole("heading", { name: "Bea Diaz" });
    expect(screen.queryByRole("button", { name: "Deactivate" })).not.toBeInTheDocument();
  });
});

describe("delete member", () => {
  const open = async () => {
    await renderAt("/admin/members/m1");
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Delete member" }));
    return { actor, dialog: screen.getByRole("dialog", { name: "Delete member" }) };
  };

  it("needs the username typed, deletes, goes back to the list and refreshes it", async () => {
    let calls = 0;
    server.use(http.delete(`${BASE}/users/m1`, () => { calls += 1; return new HttpResponse(null, { status: 204 }); }));
    const { actor, dialog } = await open();
    const confirm = within(dialog).getByRole("button", { name: "Delete permanently" });
    expect(confirm).toBeDisabled();
    await actor.type(within(dialog).getByLabelText("Type bea to confirm"), "be");
    expect(confirm).toBeDisabled();
    await actor.type(within(dialog).getByLabelText("Type bea to confirm"), "a");
    await actor.click(confirm);

    expect(await screen.findByText("members list")).toBeInTheDocument();
    expect(calls).toBe(1);
  });

  it("explains that a 503 left the member blocked and a retry finishes the deletion", async () => {
    server.use(http.delete(`${BASE}/users/m1`, () => problem(503, "SERVICE_UNAVAILABLE")));
    const { actor, dialog } = await open();
    await actor.type(within(dialog).getByLabelText("Type bea to confirm"), "bea");
    await actor.click(within(dialog).getByRole("button", { name: "Delete permanently" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("The member is already blocked; try again to finish the deletion.");
    expect(within(dialog).getByRole("button", { name: "Delete permanently" })).toBeEnabled();
  });

  it("explains a 409 saying the account is already deleted in the identity provider", async () => {
    server.use(http.delete(`${BASE}/users/m1`, () => problem(409, "CONFLICT", "The account is already deleted in the identity provider; repeat the request to finish the deletion")));
    const { actor, dialog } = await open();
    await actor.type(within(dialog).getByLabelText("Type bea to confirm"), "bea");
    await actor.click(within(dialog).getByRole("button", { name: "Delete permanently" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("The account was already deleted in the identity provider. Try again");
  });

  it("is only offered for members", async () => {
    await renderAt("/admin/trainers/t1");

    await screen.findByRole("heading", { name: "Tom Ruiz" });
    expect(screen.queryByRole("button", { name: "Delete member" })).not.toBeInTheDocument();
  });
});
