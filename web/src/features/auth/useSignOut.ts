import { useClerk } from "@clerk/react";
import { useCallback } from "react";

/**
 * Returns a sign-out function. When Clerk cannot sign out (for example the backend already revoked every
 * session after a password change) it falls back to a hard redirect so the user still lands on login.
 */
export function useSignOut(): (redirectUrl?: string) => Promise<void> {
  const { signOut } = useClerk();

  return useCallback(
    async (redirectUrl = "/") => {
      try {
        await signOut({ redirectUrl });
      } catch {
        window.location.assign(redirectUrl);
      }
    },
    [signOut],
  );
}
