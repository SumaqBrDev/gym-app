/** Provides the current auth token (for example Clerk's `getToken`), or null when signed out. */
export type TokenProvider = () => Promise<string | null>;

interface ApiConfig {
  baseUrl: string;
  getToken: TokenProvider;
}

let config: ApiConfig = {
  baseUrl: import.meta.env.VITE_API_BASE_URL ?? "",
  getToken: async () => null,
};

/** Overrides the API base URL and/or token provider; unspecified fields keep their value. */
export function configureApi(next: Partial<ApiConfig>): void {
  config = { ...config, ...next };
}

/** Error raised for any non-2xx response; `code` is the stable machine code from the API. */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly title: string;
  readonly detail?: string;

  constructor(init: { status: number; code: string; title: string; detail?: string }) {
    super(init.detail ?? init.title);
    this.name = "ApiError";
    this.status = init.status;
    this.code = init.code;
    this.title = init.title;
    this.detail = init.detail;
  }
}

interface ProblemBody {
  title?: unknown;
  detail?: unknown;
  code?: unknown;
}

async function toApiError(response: Response): Promise<ApiError> {
  const isProblem = (response.headers.get("content-type") ?? "").includes("json");
  const body: ProblemBody = isProblem ? await response.json().catch(() => ({})) : {};
  return new ApiError({
    status: response.status,
    code: typeof body.code === "string" ? body.code : "UNKNOWN",
    title: typeof body.title === "string" ? body.title : response.statusText,
    detail: typeof body.detail === "string" ? body.detail : undefined,
  });
}

/** Custom fetch used by the orval-generated hooks: adds the bearer token and maps RFC 9457 errors. */
export async function apiFetch<T>(url: string, options: RequestInit = {}): Promise<T> {
  const token = await config.getToken();
  const headers = new Headers(options.headers);
  if (token) headers.set("Authorization", `Bearer ${token}`);

  const response = await fetch(`${config.baseUrl}${url}`, { ...options, headers });
  if (!response.ok) throw await toApiError(response);
  if (response.status === 204) return undefined as T;
  return (await response.json()) as T;
}
