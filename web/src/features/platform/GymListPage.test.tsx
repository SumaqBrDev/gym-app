import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { Route, Routes } from "react-router";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { getGetGymQueryKey } from "../../shared/api/generated/platform/platform";
import { configureApi } from "../../shared/api/mutator";
import { renderWithProviders } from "../../test/renderWithProviders";
import { GymListPage } from "./GymListPage";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

const fit = { id: "g1", code: "fitcentral", name: "Fit Central", language: "es", timezone: "America/Lima", status: "ACTIVE", validUntil: "2027-01-31", logoMediaId: null };
const iron = { id: "g2", code: "ironhouse", name: "Iron House", language: "en", timezone: "America/Sao_Paulo", status: "INACTIVE", validUntil: "2026-03-05", logoMediaId: null };

function listReturns(items: unknown[]) {
  server.use(http.get(`${BASE}/platform/gyms`, () => HttpResponse.json({ items })));
}

async function renderList() {
  return renderWithProviders(
    <Routes>
      <Route path="/platform/gyms" element={<GymListPage />} />
      <Route path="/platform/gyms/new" element={<p>create page</p>} />
      <Route path="/platform/gyms/:id" element={<p>edit page</p>} />
    </Routes>,
    { route: "/platform/gyms" },
  );
}

describe("GymListPage", () => {
  it("lists every gym with code, status and valid-until date", async () => {
    listReturns([fit, iron]);
    await renderList();

    const rows = await screen.findAllByRole("listitem");
    expect(rows).toHaveLength(2);
    expect(within(rows[0]!).getByText("Fit Central")).toBeInTheDocument();
    expect(within(rows[0]!).getByText("fitcentral")).toBeInTheDocument();
    expect(within(rows[0]!).getByText("Active")).toBeInTheDocument();
    expect(within(rows[0]!).getByText(/Jan 31, 2027/)).toBeInTheDocument();
    expect(within(rows[1]!).getByText("Inactive")).toBeInTheDocument();
  });

  it("links to the create form and to each gym's edit form", async () => {
    listReturns([fit]);
    await renderList();

    expect(await screen.findByRole("link", { name: "Edit Fit Central" })).toHaveAttribute("href", "/platform/gyms/g1");
    expect(screen.getByRole("link", { name: "New gym" })).toHaveAttribute("href", "/platform/gyms/new");
  });

  it("explains how to start when there are no gyms", async () => {
    listReturns([]);
    await renderList();

    expect(await screen.findByText("No gyms yet. Create the first one to get started.")).toBeInTheDocument();
  });

  it("shows a translated error with a retry when the list cannot be loaded", async () => {
    server.use(http.get(`${BASE}/platform/gyms`, () => HttpResponse.json({ type: "about:blank", title: "x", status: 403, code: "FORBIDDEN" }, { status: 403, headers: { "Content-Type": "application/problem+json" } })));
    await renderList();

    expect(await screen.findByRole("alert")).toHaveTextContent("You do not have access");
    expect(screen.getByRole("button", { name: "Try again" })).toBeInTheDocument();
  });
});

describe("GymListPage activation", () => {
  it("asks for confirmation, deactivates and refreshes the list", async () => {
    let status = "ACTIVE";
    let calls = 0;
    server.use(
      http.get(`${BASE}/platform/gyms`, () => HttpResponse.json({ items: [{ ...fit, status }] })),
      http.post(`${BASE}/platform/gyms/g1:deactivate`, () => {
        calls += 1;
        status = "INACTIVE";
        return HttpResponse.json({ ...fit, status });
      }),
    );
    await renderList();
    const user = userEvent.setup();

    await user.click(await screen.findByRole("button", { name: "Deactivate Fit Central" }));
    expect(calls).toBe(0);
    expect(screen.getByText("Deactivate Fit Central? Its users lose access until it is activated again. No data is deleted.")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Confirm" }));

    await waitFor(() => expect(calls).toBe(1));
    expect(await screen.findByText("Inactive")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Activate Fit Central" })).toBeInTheDocument();
  });

  it("also invalidates the cached gym detail so the edit form never shows the old status", async () => {
    server.use(
      http.get(`${BASE}/platform/gyms`, () => HttpResponse.json({ items: [fit] })),
      http.post(`${BASE}/platform/gyms/g1:deactivate`, () => HttpResponse.json({ ...fit, status: "INACTIVE" })),
    );
    const view = await renderList();
    view.queryClient.setQueryData(getGetGymQueryKey("g1"), fit);
    const user = userEvent.setup();

    await user.click(await screen.findByRole("button", { name: "Deactivate Fit Central" }));
    await user.click(screen.getByRole("button", { name: "Confirm" }));

    await waitFor(() => expect(view.queryClient.getQueryState(getGetGymQueryKey("g1"))?.isInvalidated).toBe(true));
  });

  it("does nothing when the confirmation is cancelled", async () => {
    let calls = 0;
    listReturns([fit]);
    server.use(http.post(`${BASE}/platform/gyms/g1:deactivate`, () => { calls += 1; return HttpResponse.json(fit); }));
    await renderList();
    const user = userEvent.setup();

    await user.click(await screen.findByRole("button", { name: "Deactivate Fit Central" }));
    await user.click(screen.getByRole("button", { name: "Cancel" }));

    expect(calls).toBe(0);
    expect(screen.getByRole("button", { name: "Deactivate Fit Central" })).toBeInTheDocument();
  });

  it("moves focus to Confirm, and Escape cancels and returns focus to the action", async () => {
    listReturns([fit]);
    await renderList();
    const user = userEvent.setup();

    await user.click(await screen.findByRole("button", { name: "Deactivate Fit Central" }));
    expect(screen.getByRole("button", { name: "Confirm" })).toHaveFocus();

    await user.keyboard("{Escape}");
    expect(screen.queryByRole("button", { name: "Confirm" })).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Deactivate Fit Central" })).toHaveFocus();
  });

  it("activates an inactive gym", async () => {
    let calls = 0;
    listReturns([iron]);
    server.use(http.post(`${BASE}/platform/gyms/g2:activate`, () => { calls += 1; return HttpResponse.json({ ...iron, status: "ACTIVE" }); }));
    await renderList();
    const user = userEvent.setup();

    await user.click(await screen.findByRole("button", { name: "Activate Iron House" }));
    await user.click(screen.getByRole("button", { name: "Confirm" }));

    await waitFor(() => expect(calls).toBe(1));
  });

  it("shows the translated error when the action fails", async () => {
    listReturns([fit]);
    server.use(http.post(`${BASE}/platform/gyms/g1:deactivate`, () => HttpResponse.json({ type: "about:blank", title: "x", status: 404, code: "NOT_FOUND" }, { status: 404, headers: { "Content-Type": "application/problem+json" } })));
    await renderList();
    const user = userEvent.setup();

    await user.click(await screen.findByRole("button", { name: "Deactivate Fit Central" }));
    await user.click(screen.getByRole("button", { name: "Confirm" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("We could not find what you were looking for.");
  });
});
