import { ApiError } from "../../shared/api/mutator";

/** Stable machine code of a failed request, `UNKNOWN` for anything that is not an {@link ApiError}, null when there is no error. */
export function errorCodeOf(error: unknown): string | null {
  if (error instanceof ApiError) return error.code;
  return error ? "UNKNOWN" : null;
}
