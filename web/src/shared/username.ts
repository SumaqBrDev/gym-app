/**
 * Username rule of the contract (`CreateUserRequest.username`): 3 to 30 lowercase letters, digits or hyphens, not
 * starting or ending with a hyphen. Clerk stores `{gymCode}_{username}` and refuses dots, and `_` is the separator.
 */
export const USERNAME_PATTERN = /^[a-z0-9][a-z0-9-]{1,28}[a-z0-9]$/;

/** Client-side check of an already trimmed and lowercased username; the backend stays the authority. */
export function isValidUsername(username: string): boolean {
  return USERNAME_PATTERN.test(username);
}
