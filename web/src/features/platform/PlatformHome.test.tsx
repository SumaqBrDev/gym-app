import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Route, Routes } from "react-router";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "../../test/renderWithProviders";
import PlatformHome from "./PlatformHome";

const signOut = vi.hoisted(() => vi.fn());
vi.mock("../auth/useSignOut", () => ({ useSignOut: () => signOut }));
vi.mock("./DashboardPage", () => ({ DashboardPage: () => <p>dashboard page</p> }));
vi.mock("./GymListPage", () => ({ GymListPage: () => <p>gym list page</p> }));
vi.mock("./GymCreatePage", () => ({ GymCreatePage: () => <p>gym create page</p> }));
vi.mock("./GymEditPage", () => ({ GymEditPage: () => <p>gym edit page</p> }));
vi.mock("./exercises/PlatformCreateExercisePage", () => ({ PlatformCreateExercisePage: () => <p>exercise create page</p> }));
vi.mock("./exercises/PlatformExercisesPage", () => ({ PlatformExercisesPage: () => <p>exercises page</p> }));

beforeEach(() => signOut.mockReset());

function renderPlatform(route: string) {
  return renderWithProviders(
    <Routes>
      <Route path="/platform/*" element={<PlatformHome />} />
    </Routes>,
    { route },
  );
}

describe("PlatformHome shell", () => {
  it("shows the main navigation with Dashboard and Gyms", async () => {
    await renderPlatform("/platform");

    const nav = screen.getByRole("navigation", { name: "Platform" });
    expect(nav).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Dashboard" })).toHaveAttribute("href", "/platform");
    expect(screen.getByRole("link", { name: "Gyms" })).toHaveAttribute("href", "/platform/gyms");
    expect(screen.getByRole("link", { name: "Exercises" })).toHaveAttribute("href", "/platform/exercises");
  });

  it("marks the current section for assistive technology", async () => {
    await renderPlatform("/platform/gyms/new");

    expect(screen.getByRole("link", { name: "Gyms" })).toHaveAttribute("aria-current", "page");
    expect(screen.getByRole("link", { name: "Dashboard" })).not.toHaveAttribute("aria-current");
  });

  it.each([
    ["/platform", "dashboard page"],
    ["/platform/gyms", "gym list page"],
    ["/platform/gyms/new", "gym create page"],
    ["/platform/gyms/g1", "gym edit page"],
    ["/platform/exercises", "exercises page"],
    ["/platform/exercises/new", "exercise create page"],
  ])("routes %s", async (route, text) => {
    await renderPlatform(route);

    expect(await screen.findByText(text)).toBeInTheDocument();
  });

  it("signs out from the header", async () => {
    await renderPlatform("/platform");

    await userEvent.setup().click(screen.getByRole("button", { name: "Sign out" }));

    expect(signOut).toHaveBeenCalledTimes(1);
  });

});
