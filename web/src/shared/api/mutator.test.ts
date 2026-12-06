import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { afterAll, afterEach, beforeAll, describe, expect, it } from "vitest";
import { ApiError, apiFetch, configureApi } from "./mutator";

const BASE = "http://api.test";
const server = setupServer();

beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterEach(() => {
  server.resetHandlers();
  configureApi({ baseUrl: BASE, getToken: async () => null });
});
afterAll(() => server.close());

describe("apiFetch", () => {
  it("attaches the bearer token from the pluggable getToken", async () => {
    let auth: string | null = null;
    server.use(
      http.get(`${BASE}/me`, ({ request }) => {
        auth = request.headers.get("authorization");
        return HttpResponse.json({ id: "1" });
      }),
    );
    configureApi({ baseUrl: BASE, getToken: async () => "tok-123" });

    const body = await apiFetch<{ id: string }>("/me", { method: "GET" });

    expect(auth).toBe("Bearer tok-123");
    expect(body).toEqual({ id: "1" });
  });

  it("sends no Authorization header when there is no token", async () => {
    let auth: string | null = "unset";
    server.use(
      http.get(`${BASE}/me`, ({ request }) => {
        auth = request.headers.get("authorization");
        return HttpResponse.json({});
      }),
    );
    configureApi({ baseUrl: BASE, getToken: async () => null });

    await apiFetch("/me", { method: "GET" });

    expect(auth).toBeNull();
  });

  it("parses problem+json into an ApiError carrying the stable code", async () => {
    server.use(
      http.get(`${BASE}/me`, () =>
        HttpResponse.json(
          { type: "about:blank", title: "Forbidden", status: 403, detail: "Gym is blocked", code: "FORBIDDEN" },
          { status: 403, headers: { "Content-Type": "application/problem+json" } },
        ),
      ),
    );

    const error = await apiFetch("/me", { method: "GET" }).catch((e: unknown) => e);

    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 403, code: "FORBIDDEN", title: "Forbidden", detail: "Gym is blocked" });
  });

  it("falls back to an UNKNOWN code when the error body is not problem+json", async () => {
    server.use(http.get(`${BASE}/me`, () => new HttpResponse("boom", { status: 502 })));

    const error = await apiFetch("/me", { method: "GET" }).catch((e: unknown) => e);

    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 502, code: "UNKNOWN" });
  });

  it("returns undefined for 204 responses", async () => {
    server.use(http.post(`${BASE}/me/logout`, () => new HttpResponse(null, { status: 204 })));

    await expect(apiFetch("/me/logout", { method: "POST" })).resolves.toBeUndefined();
  });
});
