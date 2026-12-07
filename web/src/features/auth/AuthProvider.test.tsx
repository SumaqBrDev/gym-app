import { render } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { apiFetch, configureApi } from "../../shared/api/mutator";
import { ApiTokenBridge, requirePublishableKey } from "./AuthProvider";

const auth = vi.hoisted(() => ({ getToken: vi.fn() }));

vi.mock("@clerk/react", () => ({
  useAuth: () => ({ getToken: auth.getToken }),
}));

afterEach(() => {
  configureApi({ baseUrl: "", getToken: async () => null });
  vi.restoreAllMocks();
});

describe("requirePublishableKey", () => {
  it("returns the key when present", () => {
    expect(requirePublishableKey("pk_test_abc")).toBe("pk_test_abc");
  });

  it.each([undefined, "", "   "])("fails with a clear message when the key is %j", (value) => {
    expect(() => requirePublishableKey(value)).toThrow(/VITE_CLERK_PUBLISHABLE_KEY/);
  });
});

describe("ApiTokenBridge", () => {
  it("makes API calls use the Clerk session token", async () => {
    auth.getToken.mockResolvedValue("clerk-token");
    const fetchMock = vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response("{}", { status: 200 }));

    render(<ApiTokenBridge />);
    await apiFetch("/me", { method: "GET" });

    const headers = new Headers(fetchMock.mock.calls[0]?.[1]?.headers);
    expect(headers.get("authorization")).toBe("Bearer clerk-token");
  });
});
