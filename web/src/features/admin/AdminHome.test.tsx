import { screen } from "@testing-library/react";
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

  it("sends an unknown admin path to the settings page", async () => {
    await renderShell("/admin/nowhere");

    expect(await screen.findByRole("heading", { name: "Gym settings" })).toBeInTheDocument();
  });
});
