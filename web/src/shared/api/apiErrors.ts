import { ApiError } from "./mutator";

/** Stable machine code of a failed request, `UNKNOWN` for anything that is not an {@link ApiError}, null when there is no error. */
export function errorCodeOf(error: unknown): string | null {
  if (error instanceof ApiError) return error.code;
  return error ? "UNKNOWN" : null;
}

/** Codes of the 403 answers that block the whole account, not just one action. */
export const BLOCKED_CODES: readonly string[] = ["GYM_INACTIVE", "GYM_EXPIRED", "USER_DISABLED"];
