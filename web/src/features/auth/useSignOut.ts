import { useClerk } from "@clerk/react";
import { useCallback } from "react";

/** One-shot marker so a failing Clerk sign-out can never turn into a reload loop. */
const RELOAD_FLAG = "gym.signOut.reloaded";

/**
 * Returns a sign-out function that resolves `true` when the user is on their way out and `false`
 * when Clerk failed twice in a row. The first failure (for example the backend already revoked every
 * session after a password change) falls back to one hard redirect; a second failure is reported so
 * the caller can show an error instead of reloading forever.
 */
export function useSignOut(): (redirectUrl?: string) => Promise<boolean> {
  const { signOut } = useClerk();

  return useCallback(
    async (redirectUrl = "/") => {
      try {
        await signOut({ redirectUrl });
        window.sessionStorage.removeItem(RELOAD_FLAG);
        return true;
      } catch {
        if (window.sessionStorage.getItem(RELOAD_FLAG)) return false;
        window.sessionStorage.setItem(RELOAD_FLAG, "1");
        window.location.assign(redirectUrl);
        return true;
      }
    },
    [signOut],
  );
}

/** Clears the one-shot marker once the session is known to be healthy again. */
export function clearSignOutReloadFlag(): void {
  window.sessionStorage.removeItem(RELOAD_FLAG);
}
