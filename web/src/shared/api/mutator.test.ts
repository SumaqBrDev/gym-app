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

  it("returns undefined for an empty 2xx body of any status", async () => {
    server.use(http.post(`${BASE}/me/password`, () => new HttpResponse("", { status: 200 })));

    await expect(apiFetch("/me/password", { method: "POST" })).resolves.toBeUndefined();
  });

  it("maps a gateway HTML error to an UNKNOWN ApiError", async () => {
    server.use(
      http.get(`${BASE}/me`, () =>
        HttpResponse.html("<html>Bad Gateway</html>", { status: 502, statusText: "Bad Gateway" }),
      ),
    );

    const error = await apiFetch("/me", { method: "GET" }).catch((e: unknown) => e);

    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 502, code: "UNKNOWN" });
  });

  it("ignores a json-like body under an unrelated content type", async () => {
    server.use(
      http.get(`${BASE}/me`, () =>
        HttpResponse.text('{"code":"FORBIDDEN"}', { status: 403, headers: { "Content-Type": "text/x-json-ish" } }),
      ),
    );

    const error = await apiFetch("/me", { method: "GET" }).catch((e: unknown) => e);

    expect(error).toMatchObject({ status: 403, code: "UNKNOWN" });
  });

  it("wraps a network failure as an ApiError with code NETWORK and status 0", async () => {
    server.use(http.get(`${BASE}/me`, () => HttpResponse.error()));

    const error = await apiFetch("/me", { method: "GET" }).catch((e: unknown) => e);

    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 0, code: "NETWORK" });
  });

  it("lets an AbortError propagate unchanged", async () => {
    server.use(http.get(`${BASE}/me`, () => HttpResponse.json({})));
    const controller = new AbortController();
    controller.abort();

    const error = await apiFetch("/me", { method: "GET", signal: controller.signal }).catch((e: unknown) => e);

    expect(error).not.toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ name: "AbortError" });
  });
});
