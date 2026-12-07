import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { Route, Routes } from "react-router";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { configureApi } from "../../shared/api/mutator";
import { renderWithProviders } from "../../test/renderWithProviders";
import { GymEditPage } from "./GymEditPage";
import { GymListPage } from "./GymListPage";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

const gym = { id: "g1", code: "fitcentral", name: "Fit Central", language: "es", timezone: "America/Lima", status: "ACTIVE", validUntil: "2027-01-31", logoMediaId: null };

const admins = [
  { id: "a1", username: "ana", displayName: "Ana Diaz", status: "ACTIVE", mustChangePassword: false },
  { id: "a2", username: "luis", displayName: "Luis Paz", status: "DISABLED", mustChangePassword: true },
];

async function renderEdit(items: object[] = admins) {
  server.use(
    http.get(`${BASE}/platform/gyms/g1`, () => HttpResponse.json(gym)),
    http.get(`${BASE}/platform/gyms/g1/admins`, () => HttpResponse.json({ items })),
  );
  return renderWithProviders(
    <Routes>
      <Route path="/platform/gyms/:id" element={<GymEditPage />} />
      <Route path="/platform/gyms" element={<p>gym list page</p>} />
    </Routes>,
    { route: "/platform/gyms/g1" },
  );
}

describe("GymEditPage", () => {
  it("offers to create the gym admin from the edit page", async () => {
    await renderEdit();
    await userEvent.setup().click(await screen.findByRole("button", { name: "Create admin for Fit Central" }));

    expect(screen.getByRole("dialog", { name: "Create gym admin" })).toBeInTheDocument();
  });

  it("loads the gym with a read-only code", async () => {
    await renderEdit();

    const code = await screen.findByLabelText("Gym code");
    expect(code).toHaveValue("fitcentral");
    expect(code).toHaveAttribute("readonly");
    expect(screen.getByLabelText("Name")).toHaveValue("Fit Central");
    expect(screen.getByLabelText("Time zone")).toHaveValue("America/Lima");
    expect(screen.getByLabelText("Valid until")).toHaveValue("2027-01-31");
  });

  it("keeps save disabled until something changes", async () => {
    await renderEdit();

    expect(await screen.findByRole("button", { name: "Save changes" })).toBeDisabled();
  });

  it("patches only the changed fields, never code or status", async () => {
    let body: unknown;
    server.use(http.patch(`${BASE}/platform/gyms/g1`, async ({ request }) => { body = await request.json(); return HttpResponse.json({ ...gym, name: "Fit Central Lima" }); }));
    await renderEdit();
    const user = userEvent.setup();

    const name = await screen.findByLabelText("Name");
    await user.clear(name);
    await user.type(name, "Fit Central Lima");
    await user.click(screen.getByRole("button", { name: "Save changes" }));

    expect(await screen.findByText("gym list page")).toBeInTheDocument();
    expect(body).toEqual({ name: "Fit Central Lima" });
  });

  it("moves focus to the list heading after a successful save", async () => {
    server.use(
      http.patch(`${BASE}/platform/gyms/g1`, () => HttpResponse.json({ ...gym, name: "Fit Central 2" })),
      http.get(`${BASE}/platform/gyms`, () => HttpResponse.json({ items: [gym] })),
    );
    server.use(http.get(`${BASE}/platform/gyms/g1`, () => HttpResponse.json(gym)));
    await renderWithProviders(
      <Routes>
        <Route path="/platform/gyms/:id" element={<GymEditPage />} />
        <Route path="/platform/gyms" element={<GymListPage />} />
      </Routes>,
      { route: "/platform/gyms/g1" },
    );
    const user = userEvent.setup();

    await user.type(await screen.findByLabelText("Name"), " 2");
    await user.click(screen.getByRole("button", { name: "Save changes" }));

    expect(await screen.findByRole("heading", { name: "Gyms" })).toHaveFocus();
  });

  it("treats a whitespace-only name change as no change", async () => {
    await renderEdit();

    await userEvent.setup().type(await screen.findByLabelText("Name"), "  ");

    expect(screen.getByRole("button", { name: "Save changes" })).toBeDisabled();
  });

  it("never sends an empty PATCH when the form is submitted without changes", async () => {
    let patches = 0;
    server.use(http.patch(`${BASE}/platform/gyms/g1`, () => { patches += 1; return HttpResponse.json(gym); }));
    await renderEdit();

    const form = (await screen.findByLabelText("Name")).closest("form") as HTMLFormElement;
    fireEvent.submit(form);

    await waitFor(() => expect(screen.getByLabelText("Name")).toBeInTheDocument());
    expect(patches).toBe(0);
  });

  describe("when the gym changes on the server while editing", () => {
    const updated = { ...gym, timezone: "America/Bogota", validUntil: "2027-06-30" };

    async function refetchWith(view: Awaited<ReturnType<typeof renderEdit>>, next: typeof gym) {
      server.use(http.get(`${BASE}/platform/gyms/g1`, () => HttpResponse.json(next)));
      await view.queryClient.invalidateQueries();
    }

    it("adopts the new server values silently when the form is untouched", async () => {
      const view = await renderEdit();
      await screen.findByLabelText("Name");

      await refetchWith(view, updated);

      await waitFor(() => expect(screen.getByLabelText("Time zone")).toHaveValue("America/Bogota"));
      expect(screen.getByLabelText("Valid until")).toHaveValue("2027-06-30");
      expect(screen.queryByRole("status")).not.toBeInTheDocument();
    });

    it("keeps in-progress edits and offers a reload notice instead of overwriting them", async () => {
      const view = await renderEdit();
      const user = userEvent.setup();
      await user.type(await screen.findByLabelText("Name"), " 2");

      await refetchWith(view, updated);

      expect(await screen.findByRole("status")).toHaveTextContent("updated elsewhere");
      expect(screen.getByLabelText("Name")).toHaveValue("Fit Central 2");
      expect(screen.getByLabelText("Time zone")).toHaveValue("America/Lima");

      await user.click(screen.getByRole("button", { name: "Reload" }));

      expect(screen.getByLabelText("Name")).toHaveValue("Fit Central");
      expect(screen.getByLabelText("Time zone")).toHaveValue("America/Bogota");
      expect(screen.queryByRole("status")).not.toBeInTheDocument();
    });

    it("saves only what the user edited, so stale fields never overwrite the other admin's change", async () => {
      let body: unknown;
      server.use(http.patch(`${BASE}/platform/gyms/g1`, async ({ request }) => { body = await request.json(); return HttpResponse.json(gym); }));
      const view = await renderEdit();
      const user = userEvent.setup();
      await user.type(await screen.findByLabelText("Name"), " 2");
      await refetchWith(view, updated);
      await screen.findByRole("status");

      await user.click(screen.getByRole("button", { name: "Save changes" }));

      await screen.findByText("gym list page");
      expect(body).toEqual({ name: "Fit Central 2" });
    });
  });

  it("reports a failed save as a form error and stays on the page", async () => {
    server.use(http.patch(`${BASE}/platform/gyms/g1`, () => HttpResponse.json({ type: "about:blank", title: "x", status: 400, code: "VALIDATION_FAILED" }, { status: 400, headers: { "Content-Type": "application/problem+json" } })));
    await renderEdit();
    const user = userEvent.setup();

    await user.type(await screen.findByLabelText("Name"), " 2");
    await user.click(screen.getByRole("button", { name: "Save changes" }));

    await waitFor(() => expect(screen.getByRole("alert")).toHaveTextContent("Some of the data you entered is not valid."));
  });

  it("shows a translated error when the gym does not exist", async () => {
    server.use(http.get(`${BASE}/platform/gyms/g1`, () => HttpResponse.json({ type: "about:blank", title: "x", status: 404, code: "NOT_FOUND" }, { status: 404, headers: { "Content-Type": "application/problem+json" } })));
    await renderWithProviders(
      <Routes>
        <Route path="/platform/gyms/:id" element={<GymEditPage />} />
      </Routes>,
      { route: "/platform/gyms/g1" },
    );

    expect(await screen.findByRole("alert")).toHaveTextContent("We could not find what you were looking for.");
  });

  it("lists the gym admins with their status and says so when there are none", async () => {
    await renderEdit();
    const list = await screen.findByRole("region", { name: "Gym admins" });
    const ana = within(await within(list).findByText("Ana Diaz").then((node) => node.closest("li")!));
    expect(ana.getByText("ana")).toBeInTheDocument();
    expect(ana.getByText("Active")).toBeInTheDocument();
    expect(within(screen.getByText("Luis Paz").closest("li")!).getByText("Disabled")).toBeInTheDocument();
  });

  it("shows an empty state when the gym has no admin yet", async () => {
    await renderEdit([]);
    expect(await screen.findByText("This gym has no admin yet.")).toBeInTheDocument();
  });

  it("generates a new admin password, shows it once and refreshes the list", async () => {
    let listCalls = 0;
    await renderEdit();
    server.use(
      http.get(`${BASE}/platform/gyms/g1/admins`, () => { listCalls += 1; return HttpResponse.json({ items: admins }); }),
      http.post(`${BASE}/platform/users/a1/password-reset`, () => HttpResponse.json({ userId: "a1", newPassword: "N3w-secret" })),
    );
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("button", { name: "Generate new password for ana" }));
    await actor.click(within(screen.getByRole("dialog", { name: "Generate new password" })).getByRole("button", { name: "Generate new password" }));

    expect(await screen.findByText("N3w-secret")).toBeInTheDocument();
    expect(screen.getByText(/will not be shown again/)).toBeInTheDocument();
    await actor.click(screen.getByRole("button", { name: "I've saved it" }));
    expect(screen.queryByText("N3w-secret")).not.toBeInTheDocument();
    await waitFor(() => expect(listCalls).toBeGreaterThan(0));
  });
});
