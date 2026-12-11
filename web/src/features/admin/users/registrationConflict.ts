import { ApiError } from "../../../shared/api/mutator";

/** How an approve or reject attempt ended, reported to the page after the user was refreshed. */
export type RegistrationResult = "done" | "conflict";

/** Approve and reject answer 409 when the request is no longer awaiting approval (another admin got there first). */
export function isRegistrationConflict(error: unknown): boolean {
  return error instanceof ApiError && error.status === 409;
}
