import { renderHook } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { clearSignOutReloadFlag, useSignOut } from "./useSignOut";

const clerk = vi.hoisted(() => ({ signOut: vi.fn() }));

vi.mock("@clerk/react", () => ({ useClerk: () => ({ signOut: clerk.signOut }) }));

const assign = vi.fn();

beforeEach(() => {
  window.sessionStorage.clear();
  vi.stubGlobal("location", { ...window.location, assign });
});

afterEach(() => {
  clerk.signOut.mockReset();
  assign.mockReset();
  vi.unstubAllGlobals();
});

describe("useSignOut", () => {
  it("signs out through Clerk, optionally with a redirect url", async () => {
    clerk.signOut.mockResolvedValue(undefined);
    const { result } = renderHook(() => useSignOut());

    await expect(result.current("/?notice=password-changed")).resolves.toBe(true);

    expect(clerk.signOut).toHaveBeenCalledWith({ redirectUrl: "/?notice=password-changed" });
  });

  it("falls back to a hard redirect when Clerk cannot sign out (session already revoked)", async () => {
    clerk.signOut.mockRejectedValue(new Error("session revoked"));
    const { result } = renderHook(() => useSignOut());

    await expect(result.current("/?notice=password-changed")).resolves.toBe(true);

    expect(assign).toHaveBeenCalledWith("/?notice=password-changed");
  });

  it("does not reload twice in a row: the second failure reports it instead of looping", async () => {
    clerk.signOut.mockRejectedValue(new Error("clerk is down"));
    const { result } = renderHook(() => useSignOut());

    await result.current();
    await expect(result.current()).resolves.toBe(false);

    expect(assign).toHaveBeenCalledTimes(1);
  });

  it("marks the first failure and clears the marker once a sign-out works", async () => {
    clerk.signOut.mockRejectedValueOnce(new Error("down")).mockResolvedValueOnce(undefined);
    const { result } = renderHook(() => useSignOut());

    await result.current();
    expect(window.sessionStorage.getItem("gym.signOut.reloaded")).toBe("1");

    await result.current();
    expect(window.sessionStorage.getItem("gym.signOut.reloaded")).toBeNull();
  });

  it("clearSignOutReloadFlag removes a stale marker", () => {
    window.sessionStorage.setItem("gym.signOut.reloaded", "1");

    clearSignOutReloadFlag();

    expect(window.sessionStorage.getItem("gym.signOut.reloaded")).toBeNull();
  });

  it("allows a new reload after a sign-out that worked", async () => {
    clerk.signOut.mockRejectedValueOnce(new Error("down")).mockResolvedValueOnce(undefined).mockRejectedValueOnce(new Error("down"));
    const { result } = renderHook(() => useSignOut());

    await result.current();
    await result.current();
    await result.current();

    expect(assign).toHaveBeenCalledTimes(2);
  });
});
