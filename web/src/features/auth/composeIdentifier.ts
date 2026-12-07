/**
 * Builds the Clerk identifier `{gymCode}_{username}` (design D10/D11). The superadmin uses the
 * reserved gym code `platform`. Both parts are trimmed and lowercased because the backend stores
 * them lowercase.
 */
export function composeIdentifier(gymCode: string, username: string): string {
  return `${gymCode.trim().toLowerCase()}_${username.trim().toLowerCase()}`;
}
