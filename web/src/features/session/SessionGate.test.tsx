import { configure, screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { Route, Routes } from "react-router";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { configureApi } from "../../shared/api/mutator";
import { renderWithProviders } from "../../test/renderWithProviders";
import { SessionGate } from "./SessionGate";

// Rendering a lazy area still takes a moment under load; the assertions stay the same, only the wait grows.
configure({ asyncUtilTimeout: 5000 });

const BASE = "http://api.test";
const signOut = vi.hoisted(() => vi.fn());

vi.mock("../auth/useSignOut", () => ({ useSignOut: () => signOut, clearSignOutReloadFlag: () => undefined }));

const server = setupServer();
beforeAll(async () => {
  server.listen({ onUnhandledFrame: "error" });
  // The areas are lazy chunks: the first import transforms their whole module tree, which can outlast a findBy timeout when the
  // machine is loaded. Loading them here, under the hook timeout, keeps that cost out of the assertions.
  await Promise.all([import("../platform/PlatformHome"), import("../admin/AdminHome")]);
}, 60_000);
afterAll(() => server.close());
beforeEach(() => {
  configureApi({ baseUrl: BASE, getToken: async () => "tok" });
  signOut.mockResolvedValue(true);
  // The gym admin landing page lists members.
  server.use(http.get(`${BASE}/users`, () => HttpResponse.json({ items: [], total: 0, limit: 20, offset: 0 })));
  // The real platform shell mounts the dashboard, which loads its metrics.
  server.use(
    http.get(`${BASE}/platform/dashboard`, () =>
      HttpResponse.json({
        gyms: { total: 0, active: 0, inactive: 0, expired: 0, expiringSoon: 0 },
        users: { gymAdmins: 0, trainers: 0, members: 0 },
        membersByGym: [],
        expiringSoon: [],
      }),
    ),
  );
});
afterEach(() => {
  server.resetHandlers();
  signOut.mockReset().mockResolvedValue(true);
});

function me(overrides: Record<string, unknown> = {}) {
  server.use(
    http.get(`${BASE}/me`, () =>
      HttpResponse.json({ id: "u1", role: "GYM_ADMIN", locale: "en", flags: { mustChangePassword: false }, gym: { code: "fitcentral", name: "Fit Central", logoMediaId: null, timezone: "America/Lima" }, ...overrides }),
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

    expect(await screen.findByRole("heading", { name: "Members" })).toBeInTheDocument();
  });

  it("keeps a gym admin out of /platform", async () => {
    me({ role: "GYM_ADMIN" });
    await renderGate("/platform");

    expect(await screen.findByRole("heading", { name: "Members" })).toBeInTheDocument();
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

describe("SessionGate sign-out failure on 401", () => {
  it("shows the error screen with a retry instead of looping when sign-out fails", async () => {
    problem(401, "UNAUTHENTICATED");
    signOut.mockResolvedValue(false);
    await renderGate();

    expect(await screen.findByRole("alert")).toHaveTextContent("Your session has expired");
    expect(screen.getByRole("button", { name: "Try again" })).toBeInTheDocument();
    expect(signOut).toHaveBeenCalledTimes(1);
  });
});

describe("SessionGate language attribute", () => {
  it("sets the document language from /me even when i18n already uses that language", async () => {
    document.documentElement.lang = "es";
    me({ role: "SUPERADMIN", locale: "en" });
    await renderGate();

    await screen.findByRole("heading", { name: "Platform administration" });
    expect(document.documentElement.lang).toBe("en");
  });
});

describe("SessionGate background refetch", () => {
  it("keeps the working UI when a later /me refetch fails", async () => {
    me({ role: "SUPERADMIN" });
    const { queryClient } = await renderGate();
    await screen.findByRole("heading", { name: "Platform administration" });

    problem(403, "FORBIDDEN");
    await queryClient.refetchQueries();
    await waitFor(() => expect(queryClient.getQueryCache().getAll()[0]?.state.error).not.toBeNull());

    expect(screen.getByRole("heading", { name: "Platform administration" })).toBeInTheDocument();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it("still blocks the user when a later /me refetch reports a blocked gym", async () => {
    me({ role: "SUPERADMIN" });
    const { queryClient } = await renderGate();
    await screen.findByRole("heading", { name: "Platform administration" });

    problem(403, "GYM_EXPIRED");
    await queryClient.refetchQueries();

    expect(await screen.findByRole("heading", { name: "This gym's subscription has expired" })).toBeInTheDocument();
  });
});
