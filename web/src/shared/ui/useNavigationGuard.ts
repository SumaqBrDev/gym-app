import { useEffect, useState } from "react";
import { useBeforeUnloadGuard } from "./useBeforeUnloadGuard";

interface GuardState {
  readonly navGuard?: boolean;
}

const hasSentinel = () => (window.history.state as GuardState | null)?.navGuard === true;

/**
 * Keeps a one-time secret from being lost to navigation while `active` is true: the browser confirms before the page
 * unloads, and Back/Forward are absorbed. A sentinel history entry (same URL, same router state) is pushed on
 * activation; every `popstate` while active pushes it again, so Back lands on the same page, and it is removed when the
 * guard deactivates. Returns true once a Back/Forward was blocked, so the owner can tell the user to copy the secret.
 */
export function useNavigationGuard(active: boolean): boolean {
  const [attempted, setAttempted] = useState(false);
  useBeforeUnloadGuard(active);

  useEffect(() => {
    if (!active) return;
    function pushSentinel() {
      window.history.pushState({ ...(window.history.state as object | null), navGuard: true }, "", window.location.href);
    }
    function onPopState() {
      setAttempted(true);
      if (!hasSentinel()) pushSentinel();
    }
    pushSentinel();
    window.addEventListener("popstate", onPopState);
    return () => {
      window.removeEventListener("popstate", onPopState);
      if (hasSentinel()) window.history.back();
      setAttempted(false);
    };
  }, [active]);

  return attempted;
}
