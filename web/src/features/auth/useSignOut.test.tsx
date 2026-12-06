import { renderHook } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { useSignOut } from "./useSignOut";

const clerk = vi.hoisted(() => ({ signOut: vi.fn() }));

vi.mock("@clerk/react", () => ({ useClerk: () => ({ signOut: clerk.signOut }) }));

afterEach(() => clerk.signOut.mockReset());

describe("useSignOut", () => {
  it("signs out through Clerk, optionally with a redirect url", async () => {
    clerk.signOut.mockResolvedValue(undefined);
    const { result } = renderHook(() => useSignOut());

    await result.current("/?notice=password-changed");

    expect(clerk.signOut).toHaveBeenCalledWith({ redirectUrl: "/?notice=password-changed" });
  });

  it("falls back to a hard redirect when Clerk cannot sign out (session already revoked)", async () => {
    clerk.signOut.mockRejectedValue(new Error("session revoked"));
    const assign = vi.fn();
    vi.stubGlobal("location", { ...window.location, assign });
    const { result } = renderHook(() => useSignOut());

    await result.current("/?notice=password-changed");

    expect(assign).toHaveBeenCalledWith("/?notice=password-changed");
    vi.unstubAllGlobals();
  });
});
