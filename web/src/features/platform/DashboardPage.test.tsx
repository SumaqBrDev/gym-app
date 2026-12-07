import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { Route, Routes } from "react-router";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { configureApi } from "../../shared/api/mutator";
import { renderWithProviders } from "../../test/renderWithProviders";
import { DashboardPage } from "./DashboardPage";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

const dashboard = {
  gyms: { total: 5, active: 3, inactive: 1, expired: 1, expiringSoon: 1 },
  users: { gymAdmins: 4, trainers: 7, members: 120 },
  membersByGym: [
    { gymId: "g1", code: "fitcentral", name: "Fit Central", members: 80 },
    { gymId: "g2", code: "ironhouse", name: "Iron House", members: 0 },
  ],
  expiringSoon: [
    { gymId: "g1", code: "fitcentral", name: "Fit Central", logoMediaId: null, validUntil: "2027-01-31", daysLeft: 3, adminUsernames: ["ana", "luis"] },
    { gymId: "g3", code: "noadmin", name: "No Admin Gym", logoMediaId: null, validUntil: "2027-02-01", daysLeft: 0, adminUsernames: [] },
  ],
};

function returns(body: object) {
  server.use(http.get(`${BASE}/platform/dashboard`, () => HttpResponse.json(body)));
}

async function renderDashboard() {
  return renderWithProviders(
    <Routes>
      <Route path="/platform" element={<DashboardPage />} />
      <Route path="/platform/gyms/:id" element={<p>edit page</p>} />
    </Routes>,
    { route: "/platform" },
  );
}

describe("DashboardPage", () => {
  it("shows the gym counts", async () => {
    returns(dashboard);
    await renderDashboard();

    const counts = await screen.findByRole("region", { name: "Gyms" });
    expect(within(counts).getByText("Total").nextSibling).toHaveTextContent("5");
    expect(within(counts).getByText("Active").nextSibling).toHaveTextContent("3");
    expect(within(counts).getByText("Inactive").nextSibling).toHaveTextContent("1");
    expect(within(counts).getByText("Expired").nextSibling).toHaveTextContent("1");
    expect(within(counts).getByText("Expiring soon").nextSibling).toHaveTextContent("1");
  });

  it("shows user counts by role and members per gym", async () => {
    returns(dashboard);
    await renderDashboard();

    const users = await screen.findByRole("region", { name: "Users" });
    expect(within(users).getByText("Gym admins").nextSibling).toHaveTextContent("4");
    expect(within(users).getByText("Trainers").nextSibling).toHaveTextContent("7");
    expect(within(users).getByText("Members").nextSibling).toHaveTextContent("120");

    const members = screen.getByRole("region", { name: "Members by gym" });
    expect(within(members).getByText("Fit Central").closest("li")).toHaveTextContent("80");
    expect(within(members).getByText("Iron House").closest("li")).toHaveTextContent("0");
  });

  it("lists expiring gyms with date in UTC, days left, admins and an edit link", async () => {
    returns(dashboard);
    await renderDashboard();

    const list = await screen.findByRole("region", { name: "Expiring soon" });
    const rows = within(list).getAllByRole("listitem");
    expect(rows).toHaveLength(2);
    expect(within(rows[0]!).getByText("Fit Central")).toBeInTheDocument();
    expect(within(rows[0]!).getByText("fitcentral")).toBeInTheDocument();
    expect(within(rows[0]!).getByText(/Jan 31, 2027/)).toBeInTheDocument();
    expect(within(rows[0]!).getByText("3 days left")).toBeInTheDocument();
    expect(within(rows[0]!).getByText("ana, luis")).toBeInTheDocument();
    expect(within(rows[0]!).getByRole("link", { name: "Edit Fit Central" })).toHaveAttribute("href", "/platform/gyms/g1");
    expect(within(rows[1]!).getByText("Expires today")).toBeInTheDocument();
    expect(within(rows[1]!).getByText("No admin yet")).toBeInTheDocument();
  });

  it("opens the create admin dialog from an expiring gym row", async () => {
    returns(dashboard);
    await renderDashboard();

    const list = await screen.findByRole("region", { name: "Expiring soon" });
    await userEvent.setup().click(within(list).getByRole("button", { name: "Create admin for No Admin Gym" }));

    expect(screen.getByRole("dialog", { name: "Create gym admin" })).toBeInTheDocument();
  });

  it("says so when no gym is about to expire", async () => {
    returns({ ...dashboard, expiringSoon: [] });
    await renderDashboard();

    expect(await screen.findByText("No gym expires in the next 15 days.")).toBeInTheDocument();
  });

  it("says so when there are no gyms to count members for", async () => {
    returns({ ...dashboard, membersByGym: [] });
    await renderDashboard();

    const members = await screen.findByRole("region", { name: "Members by gym" });
    expect(within(members).getByText("No gyms yet.")).toBeInTheDocument();
    expect(within(members).queryByRole("list")).not.toBeInTheDocument();
  });

  it("falls back to the raw value when an expiry date is malformed instead of crashing", async () => {
    returns({ ...dashboard, expiringSoon: [{ ...dashboard.expiringSoon[0]!, validUntil: "not-a-date" }] });
    await renderDashboard();

    const list = await screen.findByRole("region", { name: "Expiring soon" });
    expect(within(list).getByText("Valid until not-a-date")).toBeInTheDocument();
  });

  it("shows a translated error with a retry when the dashboard cannot be loaded", async () => {
    server.use(http.get(`${BASE}/platform/dashboard`, () => HttpResponse.json({ type: "about:blank", title: "x", status: 403, code: "FORBIDDEN" }, { status: 403, headers: { "Content-Type": "application/problem+json" } })));
    await renderDashboard();

    expect(await screen.findByRole("alert")).toHaveTextContent("You do not have access");
    expect(screen.getByRole("button", { name: "Try again" })).toBeInTheDocument();
  });

  it("shows a loading state first", async () => {
    server.use(http.get(`${BASE}/platform/dashboard`, async () => new Promise(() => undefined)));
    await renderDashboard();

    expect(screen.getByText("Loading...")).toHaveAttribute("aria-busy", "true");
  });

  it("keeps the create-admin dialog open when a background refetch drops its gym from the expiring list", async () => {
    returns(dashboard);
    const { queryClient } = await renderDashboard();
    await userEvent.setup().click(await screen.findByRole("button", { name: "Create admin for Fit Central" }));
    expect(screen.getByRole("dialog", { name: "Create gym admin" })).toBeInTheDocument();

    returns({ ...dashboard, expiringSoon: dashboard.expiringSoon.slice(1) });
    await queryClient.invalidateQueries();
    await waitFor(() => expect(screen.queryByText("ana, luis")).not.toBeInTheDocument());

    expect(screen.getByRole("dialog", { name: "Create gym admin" })).toBeInTheDocument();
  });
});
