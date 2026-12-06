import { screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { Route, Routes } from "react-router";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { configureApi } from "../../shared/api/mutator";
import { renderWithProviders } from "../../test/renderWithProviders";
import { SessionGate } from "./SessionGate";

const BASE = "http://api.test";
const signOut = vi.hoisted(() => vi.fn());

vi.mock("../auth/useSignOut", () => ({ useSignOut: () => signOut }));

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => {
  server.resetHandlers();
  signOut.mockReset();
});

function me(overrides: Record<string, unknown> = {}) {
  server.use(
    http.get(`${BASE}/me`, () =>
      HttpResponse.json({ id: "u1", role: "GYM_ADMIN", locale: "en", flags: { mustChangePassword: false }, ...overrides }),
    ),
  );
}

function problem(status: number, code: string) {
  server.use(
    http.get(`${BASE}/me`, () =>
      HttpResponse.json(
        { type: "about:blank", title: "x", status, code },
        { status, headers: { "Content-Type": "application/problem+json" } },
      ),
    ),
  );
}

async function renderGate(route = "/") {
  return renderWithProviders(
    <Routes>
      <Route path="*" element={<SessionGate />} />
    </Routes>,
    { route },
  );
}

describe("SessionGate routing by role", () => {
  it("sends a superadmin to the platform area", async () => {
    me({ role: "SUPERADMIN" });
    await renderGate("/");

    expect(await screen.findByRole("heading", { name: "Platform administration" })).toBeInTheDocument();
  });

  it("sends a gym admin to the admin area", async () => {
    me({ role: "GYM_ADMIN" });
    await renderGate("/");

    expect(await screen.findByRole("heading", { name: "Gym administration" })).toBeInTheDocument();
  });

  it("keeps a gym admin out of /platform", async () => {
    me({ role: "GYM_ADMIN" });
    await renderGate("/platform");

    expect(await screen.findByRole("heading", { name: "Gym administration" })).toBeInTheDocument();
  });

  it("keeps a superadmin out of /admin", async () => {
    me({ role: "SUPERADMIN" });
    await renderGate("/admin");

    expect(await screen.findByRole("heading", { name: "Platform administration" })).toBeInTheDocument();
  });

  it.each(["TRAINER", "MEMBER"])("tells a %s to use the mobile app", async (role) => {
    me({ role });
    await renderGate("/admin");

    expect(await screen.findByRole("heading", { name: "Use the mobile app" })).toBeInTheDocument();
  });
});

describe("SessionGate blocked and forced states", () => {
  it.each([
    ["GYM_INACTIVE", "This gym is inactive"],
    ["GYM_EXPIRED", "This gym's subscription has expired"],
    ["USER_DISABLED", "Your account is disabled"],
  ])("shows the blocked screen for %s", async (code, title) => {
    problem(403, code);
    await renderGate();

    expect(await screen.findByRole("heading", { name: title })).toBeInTheDocument();
  });

  it("shows the forced password change screen for 403 PASSWORD_CHANGE_REQUIRED", async () => {
    problem(403, "PASSWORD_CHANGE_REQUIRED");
    await renderGate();

    expect(await screen.findByRole("heading", { name: "Choose a new password" })).toBeInTheDocument();
  });

  it("shows the forced password change screen when /me flags mustChangePassword", async () => {
    me({ role: "MEMBER", flags: { mustChangePassword: true } });
    await renderGate();

    expect(await screen.findByRole("heading", { name: "Choose a new password" })).toBeInTheDocument();
  });

  it("goes back to login (signs out) on 401", async () => {
    problem(401, "UNAUTHENTICATED");
    await renderGate();

    await waitFor(() => expect(signOut).toHaveBeenCalledTimes(1));
  });

  it("offers a retry on other (non-retried 4xx) errors", async () => {
    problem(403, "FORBIDDEN");
    await renderGate();

    expect(await screen.findByRole("alert")).toHaveTextContent("You do not have access");
    expect(screen.getByRole("button", { name: "Try again" })).toBeInTheDocument();
  });
});

describe("SessionGate language", () => {
  it("switches the interface to the locale from /me", async () => {
    me({ role: "SUPERADMIN", locale: "pt-BR" });
    const { i18n } = await renderGate();

    expect(await screen.findByRole("heading", { name: "Administração da plataforma" })).toBeInTheDocument();
    expect(i18n.language).toBe("pt-BR");
  });
});
