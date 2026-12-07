import { useCallback, useEffect, useRef, useState } from "react";
import { useBeforeUnloadGuard } from "./useBeforeUnloadGuard";

interface GuardState {
  readonly navGuard?: string;
}

/** Longest a release waits for the sentinel's `popstate` before giving up (a browser that never fires it). */
const RELEASE_TIMEOUT_MS = 1000;

const isSentinel = (token: string) => (window.history.state as GuardState | null)?.navGuard === token;

export interface ReleasableNavigationGuard {
  /** True once a Back/Forward was blocked. */
  readonly attempted: boolean;
  /** Disarms the guard (history sentinel and beforeunload) and resolves once the sentinel entry is gone, so the owner can navigate on a clean history. */
  readonly release: () => Promise<void>;
}

/**
 * Keeps a one-time secret from being lost to navigation while `active` is true: the browser confirms before the page
 * unloads, and Back/Forward are absorbed. A sentinel history entry (same URL, same router state) is pushed on
 * activation; every `popstate` while active pushes it again, so Back lands on the same page, and it is removed when the
 * guard deactivates, but only while the current entry is still that very sentinel (each activation has its own token), so
 * a guard never pulls the user back from a page they already moved on to. `history.back()` is asynchronous: its
 * `popstate` arrives after the guard has detached its listener. `release()` does that teardown on demand and resolves
 * after the `popstate`, for owners that navigate away right after (a `navigate` before it would leave the sentinel behind
 * the new page).
 */
export function useReleasableNavigationGuard(active: boolean): ReleasableNavigationGuard {
  const [attempted, setAttempted] = useState(false);
  const [released, setReleased] = useState(false);
  const teardownRef = useRef<(() => Promise<void>) | null>(null);
  const armed = active && !released;
  useBeforeUnloadGuard(armed);

  useEffect(() => {
    if (!active) setReleased(false);
  }, [active]);

  useEffect(() => {
    if (!armed) return;
    setAttempted(false);
    const token = crypto.randomUUID();
    let tornDown: Promise<void> | null = null;
    function pushSentinel() {
      window.history.pushState({ ...(window.history.state as object | null), navGuard: token }, "", window.location.href);
    }
    function onPopState() {
      setAttempted(true);
      if (!isSentinel(token)) pushSentinel();
    }
    function teardown(): Promise<void> {
      tornDown ??= new Promise<void>((resolve) => {
        window.removeEventListener("popstate", onPopState);
        if (!isSentinel(token)) {
          resolve();
          return;
        }
        const finish = () => {
          window.clearTimeout(timer);
          window.removeEventListener("popstate", finish);
          resolve();
        };
        const timer = window.setTimeout(finish, RELEASE_TIMEOUT_MS);
        window.addEventListener("popstate", finish);
        window.history.back();
      });
      return tornDown;
    }
    pushSentinel();
    window.addEventListener("popstate", onPopState);
    teardownRef.current = teardown;
    return () => {
      teardownRef.current = null;
      void teardown();
      setAttempted(false);
    };
  }, [armed]);

  const release = useCallback(async () => {
    const teardown = teardownRef.current;
    setReleased(true);
    await teardown?.();
  }, []);

  return { attempted, release };
}

/** Same guard for owners that never navigate away on their own; returns true once a Back/Forward was blocked, so the owner can tell the user to copy the secret. */
export function useNavigationGuard(active: boolean): boolean {
  return useReleasableNavigationGuard(active).attempted;
}
