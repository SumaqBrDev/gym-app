import { ApiError } from "./mutator";

/** Stable machine code of a failed request, `UNKNOWN` for anything that is not an {@link ApiError}, null when there is no error. */
export function errorCodeOf(error: unknown): string | null {
  if (error instanceof ApiError) return error.code;
  return error ? "UNKNOWN" : null;
}

/** Codes of the 403 answers that block the whole account, not just one action. */
export const BLOCKED_CODES: readonly string[] = ["GYM_INACTIVE", "GYM_EXPIRED", "USER_DISABLED"];

/** Codes that mean the session state changed and `/me` must be read again; not all of them replace the screen. */
export const SESSION_REFRESH_CODES: readonly string[] = [...BLOCKED_CODES, "PASSWORD_CHANGE_REQUIRED"];

const MAX_RETRIES = 2;

/** Only transient failures (network, 5xx) are retried; 4xx answers are final. */
export function shouldRetry(failureCount: number, error: unknown): boolean {
  const transient = error instanceof ApiError && (error.status === 0 || error.status >= 500);
  return transient && failureCount < MAX_RETRIES;
}
