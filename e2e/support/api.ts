/** A non-2xx answer. Only the method, path, status and the stable problem code are kept: never a token or a body. */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    method: string,
    path: string,
  ) {
    super(`${method} ${path} -> ${status} ${code}`);
  }
}

interface CallOptions {
  readonly token: string;
  readonly body?: unknown;
  readonly headers?: Record<string, string>;
}

const TIMEOUT_MS = 30_000;

/** Calls the backend with a Clerk session token and returns the parsed JSON (undefined for an empty body). */
export async function call<T>(baseUrl: string, method: string, path: string, { token, body, headers }: CallOptions): Promise<T> {
  const response = await fetch(`${baseUrl}${path}`, {
    method,
    headers: {
      Authorization: `Bearer ${token}`,
      Accept: "application/json",
      ...(body === undefined ? {} : { "Content-Type": "application/json" }),
      ...headers,
    },
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(TIMEOUT_MS),
  });
  const text = await response.text();
  const json: unknown = text ? JSON.parse(text) : undefined;
  if (!response.ok) {
    const code = typeof json === "object" && json !== null && "code" in json ? String((json as { code: unknown }).code) : "UNKNOWN";
    throw new ApiError(response.status, code, method, path);
  }
  return json as T;
}
