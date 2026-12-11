import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { Link, Route, Routes } from "react-router";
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

const problem = (status: number, code: string) =>
  HttpResponse.json({ type: "about:blank", title: "x", status, code }, { status, headers: { "Content-Type": "application/problem+json" } });
const base = { username: "bea", displayName: "Bea Diaz", status: "ACTIVE", mustChangePassword: true };
let users: Record<string, Record<string, unknown>>;
let getCalls: Record<string, number>;

beforeEach(() => {
  users = {
    m1: { id: "m1", role: "MEMBER", ...base, trainerId: "t1", membershipValidUntil: "2027-01-31" },
    t1: { id: "t1", role: "TRAINER", ...base, username: "tom", displayName: "Tom Ruiz", mustChangePassword: false },
    m2: { id: "m2", role: "MEMBER", ...base, trainerId: null, membershipValidUntil: null },
  };
  getCalls = {};
  server.use(http.get(`${BASE}/me`, () => HttpResponse.json({ id: "u1", role: "GYM_ADMIN", locale: "en", gym: { code: "fit", name: "Fit", logoMediaId: null, timezone: "UTC" } })), http.get(`${BASE}/members/:id/programs`, () => HttpResponse.json({ items: [] })), http.get(`${BASE}/users`, () => HttpResponse.json({ items: [], total: 0, limit: 100, offset: 0 })), http.get(`${BASE}/users/:id`, ({ params }) => {
    const id = String(params.id);
    getCalls[id] = (getCalls[id] ?? 0) + 1;
    return users[id] ? HttpResponse.json(users[id]) : problem(404, "NOT_FOUND");
  }));
});

const renderAt = (route: string) =>
  renderWithProviders(
    <Routes>
      <Route path="/admin/members/:id" element={<UserDetailPage role="MEMBER" />} />
      <Route path="/admin/trainers/:id" element={<UserDetailPage role="TRAINER" />} />
    </Routes>,
    { route },
  );

describe("UserDetailPage", () => {
  it("shows a member's status, password flag, trainer name and membership end", async () => {
    await renderAt("/admin/members/m1");

    expect(await screen.findByRole("heading", { name: "Bea Diaz" })).toBeInTheDocument();
    expect(screen.getByText("bea")).toBeInTheDocument();
    expect(screen.getByText("Active")).toBeInTheDocument();
    expect(screen.getByText("Must change password").nextElementSibling).toHaveTextContent("Yes");
    expect(await screen.findByText("Tom Ruiz", { selector: "dd" })).toBeInTheDocument();
    expect(screen.getByText("Jan 31, 2027")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back to members" })).toHaveAttribute("href", "/admin/members");
  });

  it("shows unassigned trainer and unset membership for a member without them", async () => {
    await renderAt("/admin/members/m2");

    expect(await screen.findByText("Not assigned")).toBeInTheDocument();
    expect(screen.getByText("Membership valid until").nextElementSibling).toHaveTextContent("Not set");
  });

  it("lists the member's programs on their detail but not on a trainer's", async () => {
    server.use(http.get(`${BASE}/members/m1/programs`, () => HttpResponse.json({ items: [{ id: "p1", memberId: "m1", createdBy: null, source: "TRAINER", name: "Strength", daysPerWeek: 1, active: false, days: [] }] })));
    await renderAt("/admin/members/m1");
    expect(await screen.findByRole("link", { name: /^Strength/ })).toBeInTheDocument();
    expect(screen.getByRole("heading", { name: "Programs" })).toBeInTheDocument();
  });

  it("does not ask for programs on a trainer's detail", async () => {
    await renderAt("/admin/trainers/t1");
    await screen.findByRole("heading", { name: "Tom Ruiz" });
    expect(screen.queryByRole("heading", { name: "Programs" })).not.toBeInTheDocument();
  });

  it("omits trainer and membership for a trainer", async () => {
    await renderAt("/admin/trainers/t1");

    expect(await screen.findByRole("heading", { name: "Tom Ruiz" })).toBeInTheDocument();
    expect(screen.queryByText("Membership valid until")).not.toBeInTheDocument();
    expect(screen.queryByText("Trainer")).not.toBeInTheDocument();
    expect(screen.getByText("Must change password").nextElementSibling).toHaveTextContent("No");
  });

  it("sends a user opened under the wrong role to the right section", async () => {
    await renderAt("/admin/members/t1");

    expect(await screen.findByRole("link", { name: "Back to trainers" })).toBeInTheDocument();
  });

  it("shows a translated error and a retry for an unknown user", async () => {
    await renderAt("/admin/members/nope");

    expect(await screen.findByRole("alert")).toHaveTextContent("We could not find what you were looking for.");
    expect(screen.getByRole("link", { name: "Back to members" })).toBeInTheDocument();
  });

  it("regenerates the password through the shared dialog and shows it once", async () => {
    server.use(http.post(`${BASE}/users/m1/password-reset`, () => HttpResponse.json({ userId: "m1", newPassword: "N3w-secret" })));
    await renderAt("/admin/members/m1");
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Generate new password" }));
    await actor.click(within(screen.getByRole("dialog")).getByRole("button", { name: "Generate new password" }));

    expect(await screen.findByText("N3w-secret")).toBeInTheDocument();
    const before = getCalls.m1;
    await actor.click(screen.getByRole("button", { name: "I've saved it" }));

    await waitFor(() => expect(getCalls.m1).toBeGreaterThan(before!));
    expect(screen.queryByText("N3w-secret")).not.toBeInTheDocument();
  });

  it("renames the user, sending only the display name, and refreshes the detail", async () => {
    const bodies: unknown[] = [];
    server.use(http.patch(`${BASE}/users/m1`, async ({ request }) => {
      bodies.push(await request.json());
      users.m1 = { ...users.m1!, displayName: "Beatriz Diaz" };
      return HttpResponse.json(users.m1);
    }));
    await renderAt("/admin/members/m1");
    const actor = userEvent.setup();
    const input = await screen.findByLabelText("Display name");
    expect(screen.getByRole("button", { name: "Save name" })).toBeDisabled();
    await actor.clear(input);
    await actor.type(input, "  Beatriz Diaz ");
    await actor.click(screen.getByRole("button", { name: "Save name" }));

    expect(await screen.findByRole("heading", { name: "Beatriz Diaz" })).toBeInTheDocument();
    expect(bodies).toEqual([{ displayName: "Beatriz Diaz" }]);
    expect(screen.getByLabelText("Display name")).toHaveValue("Beatriz Diaz");
    expect(screen.getByText("Name saved.")).toBeInTheDocument();
  });

  it("does not carry an unsaved name draft over to another user", async () => {
    users.m2 = { ...users.m2!, displayName: "Carla Gil" };
    await renderWithProviders(
      <>
        <Link to="/admin/members/m1">first member</Link>
        <Link to="/admin/members/m2">other member</Link>
        <Routes><Route path="/admin/members/:id" element={<UserDetailPage role="MEMBER" />} /></Routes>
      </>,
      { route: "/admin/members/m1" },
    );
    const actor = userEvent.setup();
    await screen.findByRole("heading", { name: "Bea Diaz" });
    await actor.click(screen.getByRole("link", { name: "other member" }));
    await screen.findByRole("heading", { name: "Carla Gil" });
    await actor.click(screen.getByRole("link", { name: "first member" }));
    await actor.type(await screen.findByLabelText("Display name"), " draft");
    await actor.click(screen.getByRole("link", { name: "other member" }));

    expect(await screen.findByRole("heading", { name: "Carla Gil" })).toBeInTheDocument();
    expect(screen.getByLabelText("Display name")).toHaveValue("Carla Gil");
  });

  it("rejects an empty display name without calling the API", async () => {
    const bodies: unknown[] = [];
    server.use(http.patch(`${BASE}/users/m1`, async ({ request }) => { bodies.push(await request.json()); return HttpResponse.json(users.m1); }));
    await renderAt("/admin/members/m1");
    const actor = userEvent.setup();
    await actor.clear(await screen.findByLabelText("Display name"));
    await actor.click(screen.getByRole("button", { name: "Save name" }));

    expect(screen.getByRole("alert")).toHaveTextContent("Enter a display name.");
    expect(bodies).toHaveLength(0);
  });


  describe("self-registration states", () => {
    beforeEach(() => {
      users.p1 = { id: "p1", role: "MEMBER", ...base, username: "pia", displayName: "Pia Lopez", status: "AWAITING_APPROVAL", mustChangePassword: false, trainerId: null, membershipValidUntil: null };
      users.r1 = { ...users.p1, id: "r1", username: "rex", displayName: "Rex Soto", status: "REJECTED" };
    });

    it("offers approve, reject and delete for a member awaiting approval, and no lifecycle actions", async () => {
      await renderAt("/admin/members/p1");

      expect(await screen.findByRole("button", { name: "Approve" })).toBeInTheDocument();
      expect(screen.getByRole("button", { name: "Reject" })).toBeInTheDocument();
      expect(screen.getByRole("button", { name: "Delete member" })).toBeInTheDocument();
      expect(screen.getByText("Awaiting approval")).toBeInTheDocument();
      expect(screen.queryByRole("button", { name: "Generate new password" })).not.toBeInTheDocument();
      expect(screen.queryByRole("button", { name: "Deactivate" })).not.toBeInTheDocument();
      expect(screen.queryByLabelText("New end date")).not.toBeInTheDocument();
    });

    it("offers only delete for a rejected member", async () => {
      await renderAt("/admin/members/r1");

      expect(await screen.findByRole("button", { name: "Delete member" })).toBeInTheDocument();
      expect(screen.getByText("Rejected")).toBeInTheDocument();
      expect(screen.queryByRole("button", { name: "Approve" })).not.toBeInTheDocument();
      expect(screen.queryByRole("button", { name: "Reject" })).not.toBeInTheDocument();
    });

    it("does not offer approve or reject for an active member", async () => {
      await renderAt("/admin/members/m1");

      await screen.findByRole("heading", { name: "Bea Diaz" });
      expect(screen.queryByRole("button", { name: "Approve" })).not.toBeInTheDocument();
      expect(screen.queryByRole("button", { name: "Reject" })).not.toBeInTheDocument();
    });

    it("approves with the prefilled date and shows the member as active", async () => {
      let approved = false;
      server.use(
        http.post(`${BASE}/users/p1\\:approve`, () => { approved = true; users.p1 = { ...users.p1, status: "ACTIVE", membershipValidUntil: "2027-01-31" }; return HttpResponse.json(users.p1); }),
      );
      await renderAt("/admin/members/p1");
      const actor = userEvent.setup();

      await actor.click(await screen.findByRole("button", { name: "Approve" }));
      await actor.click(screen.getByRole("button", { name: "Approve registration" }));

      await waitFor(() => expect(approved).toBe(true));
      expect(await screen.findByText("Active")).toBeInTheDocument();
      expect(screen.queryByRole("button", { name: "Approve" })).not.toBeInTheDocument();
    });

    it("tells the admin the request was already handled and shows the current state after a conflict", async () => {
      server.use(http.post(`${BASE}/users/p1\\:reject`, () => { users.p1 = { ...users.p1, status: "ACTIVE", membershipValidUntil: "2027-01-31" }; return problem(409, "CONFLICT"); }));
      await renderAt("/admin/members/p1");
      const actor = userEvent.setup();

      await actor.click(await screen.findByRole("button", { name: "Reject" }));
      await actor.click(screen.getByRole("button", { name: "Reject registration" }));

      const notice = await screen.findByRole("alert");
      expect(notice).toHaveTextContent("Another admin already handled this registration. The member is shown as it is now.");
      expect(await screen.findByText("Active")).toBeInTheDocument();
      await waitFor(() => expect(notice).toHaveFocus());
    });

    it("says the registration changed, not that it was handled, when a 409 leaves it awaiting approval", async () => {
      server.use(http.post(`${BASE}/users/p1\\:approve`, () => problem(409, "CONFLICT")));
      await renderAt("/admin/members/p1");
      const actor = userEvent.setup();

      await actor.click(await screen.findByRole("button", { name: "Approve" }));
      await actor.click(screen.getByRole("button", { name: "Approve registration" }));

      const notice = await screen.findByRole("alert");
      expect(notice).toHaveTextContent("This registration changed while you were working. Review it and try again.");
      expect(screen.getByRole("button", { name: "Approve" })).toBeInTheDocument();
      await waitFor(() => expect(notice).toHaveFocus());

      await actor.click(screen.getByRole("button", { name: "Reject" }));
      expect(screen.queryByText(/changed while you were working/)).not.toBeInTheDocument();
    });

    it("moves focus to the heading after an approval removes the buttons", async () => {
      server.use(http.post(`${BASE}/users/p1\\:approve`, () => { users.p1 = { ...users.p1, status: "ACTIVE", membershipValidUntil: "2027-01-31" }; return HttpResponse.json(users.p1); }));
      await renderAt("/admin/members/p1");
      const actor = userEvent.setup();

      await actor.click(await screen.findByRole("button", { name: "Approve" }));
      await actor.click(screen.getByRole("button", { name: "Approve registration" }));

      await waitFor(() => expect(screen.getByRole("heading", { name: "Pia Lopez" })).toHaveFocus());
      expect(screen.queryByRole("button", { name: "Approve" })).not.toBeInTheDocument();
    });

    it("moves focus to the heading after a rejection", async () => {
      server.use(http.post(`${BASE}/users/p1\\:reject`, () => { users.p1 = { ...users.p1, status: "REJECTED" }; return HttpResponse.json(users.p1); }));
      await renderAt("/admin/members/p1");
      const actor = userEvent.setup();

      await actor.click(await screen.findByRole("button", { name: "Reject" }));
      await actor.click(screen.getByRole("button", { name: "Reject registration" }));

      await waitFor(() => expect(screen.getByRole("heading", { name: "Pia Lopez" })).toHaveFocus());
      expect(screen.getByText("Rejected")).toBeInTheDocument();
    });
  });
});
