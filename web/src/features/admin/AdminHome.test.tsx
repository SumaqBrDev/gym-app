import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { Route, Routes } from "react-router";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { configureApi } from "../../shared/api/mutator";
import { renderWithProviders } from "../../test/renderWithProviders";
import AdminHome from "./AdminHome";

const BASE = "http://api.test";
const signOut = vi.hoisted(() => vi.fn());
vi.mock("../auth/useSignOut", () => ({ useSignOut: () => signOut }));

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => {
  server.use(http.get(`${BASE}/users`, () => HttpResponse.json({ items: [], total: 0, limit: 20, offset: 0 })));
  configureApi({ baseUrl: BASE, getToken: async () => "tok" });
  server.use(http.get(`${BASE}/me`, () => HttpResponse.json({ id: "u1", role: "GYM_ADMIN", locale: "en", gym: { code: "fitcentral", name: "Fit Central", logoMediaId: null, timezone: "America/Lima" } })));
});
afterEach(() => {
  server.resetHandlers();
  signOut.mockReset();
});

const renderShell = (route: string) => renderWithProviders(<Routes><Route path="/admin/*" element={<AdminHome />} /></Routes>, { route });

describe("AdminHome", () => {
  it("shows the gym name in the header, a navigation landmark and a working sign-out", async () => {
    await renderShell("/admin/settings");

    expect(await screen.findByText("Fit Central")).toBeInTheDocument();
    expect(screen.getByRole("navigation", { name: "Gym administration" })).toBeInTheDocument();
    await userEvent.setup().click(screen.getByRole("button", { name: "Sign out" }));
    expect(signOut).toHaveBeenCalledTimes(1);
  });

  it("links to the exercise catalog from the navigation and renders it", async () => {
    server.use(http.get(`${BASE}/exercises`, () => HttpResponse.json({ items: [], total: 0, limit: 20, offset: 0 })));
    await renderShell("/admin/exercises");

    expect(within(await screen.findByRole("navigation", { name: "Gym administration" })).getByRole("link", { name: "Exercises" })).toHaveAttribute("href", "/admin/exercises");
    expect(await screen.findByText("No exercises yet.")).toBeInTheDocument();
  });

  it("shows the gym logo in the header when the gym has one", async () => {
    server.use(http.get(`${BASE}/me`, () => HttpResponse.json({ id: "u1", role: "GYM_ADMIN", locale: "en", gym: { code: "fitcentral", name: "Fit Central", logoMediaId: "m1", logoUrl: "https://cdn.test/logo.png", timezone: "America/Lima" } })));
    await renderShell("/admin/members");

    expect(await screen.findByRole("img", { name: "Fit Central logo" })).toHaveAttribute("src", "https://cdn.test/logo.png");
  });

  it("refreshes /me once when the signed header logo URL stops loading, and shows the fresh URL", async () => {
    let meCalls = 0;
    server.use(
      http.get(`${BASE}/me`, () => {
        meCalls += 1;
        return HttpResponse.json({ id: "u1", role: "GYM_ADMIN", locale: "en", gym: { code: "fitcentral", name: "Fit Central", logoMediaId: "m1", logoUrl: `https://cdn.test/logo.png?sig=${meCalls}`, timezone: "America/Lima" } });
      }),
    );
    await renderShell("/admin/members");
    const img = await screen.findByRole("img", { name: "Fit Central logo" });
    expect(img).toHaveAttribute("src", "https://cdn.test/logo.png?sig=1");

    fireEvent.error(img);

    await waitFor(() => expect(screen.getByRole("img", { name: "Fit Central logo" })).toHaveAttribute("src", "https://cdn.test/logo.png?sig=2"));
    expect(meCalls).toBe(2);
  });

  it("sends /admin and unknown admin paths to the members list", async () => {
    await renderShell("/admin");
    expect(await screen.findByRole("heading", { name: "Members" })).toBeInTheDocument();
  });

  it("links to members, trainers and settings and marks the current section", async () => {
    await renderShell("/admin/members");
    const nav = await screen.findByRole("navigation", { name: "Gym administration" });

    expect(within(nav).getByRole("link", { name: "Members" })).toHaveAttribute("aria-current", "page");
    expect(within(nav).getByRole("link", { name: "Trainers" })).toHaveAttribute("href", "/admin/trainers");
    await userEvent.setup().click(within(nav).getByRole("link", { name: "Settings" }));
    expect(await screen.findByRole("heading", { name: "Gym settings" })).toBeInTheDocument();
  });

  it("shows the trainers list under /admin/trainers", async () => {
    await renderShell("/admin/trainers");
    expect(await screen.findByRole("heading", { name: "Trainers" })).toBeInTheDocument();
  });


  describe("pending registrations badge", () => {
    const withPending = (total: number, seen?: URLSearchParams[]) =>
      server.use(http.get(`${BASE}/users`, ({ request }) => {
        const params = new URL(request.url).searchParams;
        seen?.push(params);
        return params.get("status") === "AWAITING_APPROVAL" ? HttpResponse.json({ items: [], total, limit: 1, offset: 0 }) : HttpResponse.json({ items: [], total: 0, limit: 20, offset: 0 });
      }));

    it("shows how many members await approval next to Members, with an accessible name", async () => {
      const seen: URLSearchParams[] = [];
      withPending(3, seen);
      await renderShell("/admin/settings");

      const link = within(await screen.findByRole("navigation", { name: "Gym administration" })).getByRole("link", { name: /Members/ });
      await waitFor(() => expect(link).toHaveAccessibleName("Members, 3 awaiting approval"));
      expect(seen.some((params) => params.get("role") === "MEMBER" && params.get("status") === "AWAITING_APPROVAL")).toBe(true);
    });

    it("uses the singular for one and shows nothing for none", async () => {
      withPending(1);
      const view = await renderShell("/admin/settings");
      const nav = await screen.findByRole("navigation", { name: "Gym administration" });
      await waitFor(() => expect(within(nav).getByRole("link", { name: /Members/ })).toHaveAccessibleName("Members, 1 awaiting approval"));
      view.unmount();

      withPending(0);
      await renderShell("/admin/settings");
      const emptyNav = await screen.findByRole("navigation", { name: "Gym administration" });
      await waitFor(() => expect(within(emptyNav).getByRole("link", { name: "Members" })).toBeInTheDocument());
    });

    it("shows a question-mark indicator with an accessible label when the count cannot be loaded", async () => {
      server.use(http.get(`${BASE}/users`, () => HttpResponse.json({ type: "about:blank", title: "x", status: 503, code: "SERVICE_UNAVAILABLE" }, { status: 503, headers: { "Content-Type": "application/problem+json" } })));
      await renderShell("/admin/settings");

      const nav = await screen.findByRole("navigation", { name: "Gym administration" });
      const link = within(nav).getByRole("link", { name: /Members/ });
      await waitFor(() => expect(link).toHaveAccessibleName("Members, The number of members awaiting approval could not be loaded"));
      expect(within(link).getByTitle("The number of members awaiting approval could not be loaded")).toHaveTextContent("?");
    });
  });
});
