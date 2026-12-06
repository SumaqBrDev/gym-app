import { act, renderHook, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { configureApi } from "../api/mutator";
import { validateMediaFile } from "./mediaRules";
import { useMediaUpload } from "./useMediaUpload";

const BASE = "http://api.test";
const STORAGE = "https://storage.test/bucket/key";
const SIGNED_URL = `${STORAGE}?signature=abc`;
// jsdom enforces CORS on XHR: storage must allow the web origin, the PUT method and the signed headers.
const CORS = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Methods": "PUT", "Access-Control-Allow-Headers": "*" };
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

function fileOf(type: string, size = 10, name = "file"): File {
  const file = new File([new Uint8Array(Math.min(size, 10))], name, { type });
  // Large files are simulated: the rules only read `size`.
  Object.defineProperty(file, "size", { value: size });
  return file;
}

function problem(status: number, code: string) {
  return HttpResponse.json({ type: "about:blank", title: "x", status, code }, { status, headers: { "Content-Type": "application/problem+json" } });
}

interface Calls {
  created: unknown[];
  putHeaders: Headers[];
  completed: string[];
}

const createdResponse = () => HttpResponse.json({ id: "m1", uploadUrl: SIGNED_URL, expiresAt: "2030-01-01T00:00:00Z", headers: { "Content-Type": "image/png" } }, { status: 201 });

function mockBackend(overrides: { create?: () => Response | Promise<Response>; put?: () => Response | Promise<Response>; complete?: () => Response } = {}): Calls {
  const calls: Calls = { created: [], putHeaders: [], completed: [] };
  server.use(
    http.post(`${BASE}/media/uploads`, async ({ request }) => {
      calls.created.push(await request.json());
      return overrides.create?.() ?? HttpResponse.json({ id: "m1", uploadUrl: SIGNED_URL, expiresAt: "2030-01-01T00:00:00Z", headers: { "Content-Type": "image/png" } }, { status: 201 });
    }),
    http.options(STORAGE, () => new HttpResponse(null, { status: 204, headers: CORS })),
    http.put(STORAGE, async ({ request }) => {
      calls.putHeaders.push(new Headers(request.headers));
      return overrides.put?.() ?? new HttpResponse(null, { status: 200, headers: CORS });
    }),
    http.post(`${BASE}/media/uploads/m1:complete`, () => {
      calls.completed.push("m1");
      return overrides.complete?.() ?? HttpResponse.json({ id: "m1", purpose: "GYM_LOGO", status: "READY", contentType: "image/png", sizeBytes: 10 });
    }),
  );
  return calls;
}

describe("validateMediaFile", () => {
  it("accepts a logo image up to 2 MB and rejects other types and bigger files", () => {
    expect(validateMediaFile("GYM_LOGO", fileOf("image/png", 2 * 1024 * 1024))).toBeNull();
    expect(validateMediaFile("GYM_LOGO", fileOf("image/png", 2 * 1024 * 1024 + 1))).toBe("tooLarge");
    expect(validateMediaFile("GYM_LOGO", fileOf("image/gif"))).toBe("badType");
    expect(validateMediaFile("GYM_LOGO", fileOf("video/mp4"))).toBe("badType");
  });

  it("allows mp4 up to 50 MB and images or animations up to 5 MB for exercise media", () => {
    expect(validateMediaFile("EXERCISE_MEDIA", fileOf("video/mp4", 50 * 1024 * 1024))).toBeNull();
    expect(validateMediaFile("EXERCISE_MEDIA", fileOf("video/mp4", 50 * 1024 * 1024 + 1))).toBe("tooLarge");
    expect(validateMediaFile("EXERCISE_MEDIA", fileOf("image/gif", 5 * 1024 * 1024))).toBeNull();
    expect(validateMediaFile("EXERCISE_MEDIA", fileOf("image/webp", 5 * 1024 * 1024 + 1))).toBe("tooLarge");
    expect(validateMediaFile("EXERCISE_MEDIA", fileOf("video/webm"))).toBe("badType");
  });

  it("rejects an empty file", () => {
    expect(validateMediaFile("GYM_LOGO", fileOf("image/png", 0))).toBe("empty");
  });
});

describe("useMediaUpload", () => {
  it("announces, uploads straight to storage with the signed headers and no bearer token, completes, and returns the media id", async () => {
    const calls = mockBackend();
    const { result } = renderHook(() => useMediaUpload());

    let id: string | null = null;
    await act(async () => {
      id = await result.current.upload(fileOf("image/png"), "GYM_LOGO");
    });

    expect(id).toBe("m1");
    expect(calls.created).toEqual([{ purpose: "GYM_LOGO", contentType: "image/png", sizeBytes: 10 }]);
    expect(calls.putHeaders).toHaveLength(1);
    expect(calls.putHeaders[0]?.get("content-type")).toBe("image/png");
    expect(calls.putHeaders[0]?.get("authorization")).toBeNull();
    expect(calls.completed).toEqual(["m1"]);
    expect(result.current.status).toBe("done");
    expect(result.current.percent).toBe(100);
  });

  it("refuses an invalid file without calling the API", async () => {
    const calls = mockBackend();
    const { result } = renderHook(() => useMediaUpload());

    let id: string | null = "x";
    await act(async () => {
      id = await result.current.upload(fileOf("image/gif"), "GYM_LOGO");
    });

    expect(id).toBeNull();
    expect(result.current.errorKey).toBe("media.errors.badType");
    expect(calls.created).toHaveLength(0);
  });

  it.each([
    ["too many pending uploads", { create: () => problem(429, "TOO_MANY_PENDING_UPLOADS") }, "media.errors.tooManyPending"],
    ["service unavailable on announce", { create: () => problem(503, "SERVICE_UNAVAILABLE") }, "errors.SERVICE_UNAVAILABLE"],
    ["storage refusing the PUT", { put: () => new HttpResponse(null, { status: 403, headers: CORS }) }, "media.errors.putFailed"],
    ["file not found in storage on complete (409)", { complete: () => problem(409, "CONFLICT") }, "media.errors.notUploaded"],
    ["stored file not matching what was announced (400)", { complete: () => problem(400, "VALIDATION_FAILED") }, "media.errors.mismatch"],
  ])("maps %s to a translated message", async (_name, overrides, key) => {
    mockBackend(overrides);
    const { result } = renderHook(() => useMediaUpload());

    let id: string | null = "x";
    await act(async () => {
      id = await result.current.upload(fileOf("image/png"), "GYM_LOGO");
    });

    expect(id).toBeNull();
    expect(result.current.status).toBe("error");
    expect(result.current.errorKey).toBe(key);
  });

  it("aborts the upload on unmount and never completes it", async () => {
    let putStarted = false;
    const calls = mockBackend({
      put: () => {
        putStarted = true;
        return new Promise<Response>(() => undefined);
      },
    });
    const { result, unmount } = renderHook(() => useMediaUpload());

    let pending: Promise<string | null> = Promise.resolve("x");
    act(() => {
      pending = result.current.upload(fileOf("image/png"), "GYM_LOGO");
    });
    await waitFor(() => expect(putStarted).toBe(true));
    unmount();

    await expect(pending).resolves.toBeNull();
    expect(calls.completed).toHaveLength(0);
  });

  it("does not start the PUT nor complete when the component unmounts while the upload is being announced", async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    const calls = mockBackend({
      create: async () => {
        await gate;
        return createdResponse();
      },
    });
    const { result, unmount } = renderHook(() => useMediaUpload());

    let pending: Promise<string | null> = Promise.resolve("x");
    act(() => {
      pending = result.current.upload(fileOf("image/png"), "GYM_LOGO");
    });
    await waitFor(() => expect(calls.created).toHaveLength(1));
    unmount();
    release();

    await expect(pending).resolves.toBeNull();
    expect(calls.putHeaders).toHaveLength(0);
    expect(calls.completed).toHaveLength(0);
  });

  it("reports upload progress capped at 99 until the upload is verified, then 100", async () => {
    class FakeXhr {
      static last: FakeXhr | null = null;
      status = 200;
      upload: { onprogress: ((event: { lengthComputable: boolean; loaded: number; total: number }) => void) | null } = { onprogress: null };
      onload: (() => void) | null = null;
      onerror: (() => void) | null = null;
      onabort: (() => void) | null = null;
      constructor() {
        FakeXhr.last = this;
      }
      open() {}
      setRequestHeader() {}
      send() {}
      abort() {}
    }
    vi.stubGlobal("XMLHttpRequest", FakeXhr);
    try {
      let releaseComplete: () => void = () => undefined;
      const completeGate = new Promise<void>((resolve) => {
        releaseComplete = resolve;
      });
      mockBackend();
      server.use(
        http.post(`${BASE}/media/uploads/m1:complete`, async () => {
          await completeGate;
          return HttpResponse.json({ id: "m1", purpose: "GYM_LOGO", status: "READY", contentType: "image/png", sizeBytes: 10 });
        }),
      );
      const { result } = renderHook(() => useMediaUpload());

      let pending: Promise<string | null> = Promise.resolve("x");
      act(() => {
        pending = result.current.upload(fileOf("image/png"), "GYM_LOGO");
      });
      await waitFor(() => expect(FakeXhr.last?.upload.onprogress).toBeTypeOf("function"));
      act(() => FakeXhr.last?.upload.onprogress?.({ lengthComputable: true, loaded: 50, total: 100 }));
      expect(result.current.percent).toBe(50);
      act(() => FakeXhr.last?.upload.onprogress?.({ lengthComputable: true, loaded: 100, total: 100 }));
      expect(result.current.percent).toBe(99);
      expect(result.current.status).toBe("uploading");

      await act(async () => {
        FakeXhr.last?.onload?.();
      });
      expect(result.current.percent).toBe(99);
      releaseComplete();
      await act(async () => {
        await pending;
      });
      expect(result.current.percent).toBe(100);
      expect(result.current.status).toBe("done");
    } finally {
      vi.unstubAllGlobals();
    }
  });

  it("lets a second upload supersede the first, which never reports", async () => {
    let release: () => void = () => undefined;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    let announced = 0;
    const calls = mockBackend({
      create: async () => {
        announced += 1;
        if (announced === 1) await gate;
        return createdResponse();
      },
    });
    const { result } = renderHook(() => useMediaUpload());

    let first: Promise<string | null> = Promise.resolve("x");
    act(() => {
      first = result.current.upload(fileOf("image/png"), "GYM_LOGO");
    });
    await waitFor(() => expect(calls.created).toHaveLength(1));
    let second: string | null = null;
    await act(async () => {
      second = await result.current.upload(fileOf("image/png"), "GYM_LOGO");
    });
    release();

    await expect(first).resolves.toBeNull();
    expect(second).toBe("m1");
    expect(calls.putHeaders).toHaveLength(1);
    expect(calls.completed).toHaveLength(1);
    expect(result.current.status).toBe("done");
  });
});
