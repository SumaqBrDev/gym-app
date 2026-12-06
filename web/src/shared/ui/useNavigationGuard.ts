import { useEffect, useState } from "react";
import { useBeforeUnloadGuard } from "./useBeforeUnloadGuard";

interface GuardState {
  readonly navGuard?: string;
}

const isSentinel = (token: string) => (window.history.state as GuardState | null)?.navGuard === token;

/**
 * Keeps a one-time secret from being lost to navigation while `active` is true: the browser confirms before the page
 * unloads, and Back/Forward are absorbed. A sentinel history entry (same URL, same router state) is pushed on
 * activation; every `popstate` while active pushes it again, so Back lands on the same page, and it is removed when the
 * guard deactivates, but only while the current entry is still that very sentinel (each activation has its own token), so
 * a guard never pulls the user back from a page they already moved on to. `history.back()` is asynchronous: its
 * `popstate` arrives after the guard has detached its listener. Returns true once a Back/Forward was blocked, so the owner can tell the user to copy the secret.
 */
export function useNavigationGuard(active: boolean): boolean {
  const [attempted, setAttempted] = useState(false);
  useBeforeUnloadGuard(active);

  useEffect(() => {
    if (!active) return;
    setAttempted(false);
    const token = crypto.randomUUID();
    function pushSentinel() {
      window.history.pushState({ ...(window.history.state as object | null), navGuard: token }, "", window.location.href);
    }
    function onPopState() {
      setAttempted(true);
      if (!isSentinel(token)) pushSentinel();
    }
    pushSentinel();
    window.addEventListener("popstate", onPopState);
    return () => {
      window.removeEventListener("popstate", onPopState);
      if (isSentinel(token)) window.history.back();
      setAttempted(false);
    };
  }, [active]);

  return attempted;
}
