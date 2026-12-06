import { useQueryClient, type QueryKey } from "@tanstack/react-query";
import { useCallback, useMemo, useRef } from "react";

/** Handlers to spread on the `<img>` (`onError`, `onLoad`) or `<video>` (`onError`, `onLoadedData`) that shows the media. */
export interface SignedUrlHandlers {
  readonly onError: () => void;
  readonly onLoad: () => void;
}

/**
 * Handlers for an `<img>` or `<video>` showing signed media. Signed URLs expire, so a load failure invalidates the query
 * that carries the URL to get a fresh one. It retries once per failure streak: the attempt counter is cleared only when
 * the media loads, not when the URL changes, so media that is really gone never loops through fresh URLs.
 */
export function useSignedUrlRefreshOnError(url: string | null | undefined, queryKey: QueryKey): SignedUrlHandlers {
  const queryClient = useQueryClient();
  const retried = useRef(false);

  const onError = useCallback(() => {
    if (!url || retried.current) return;
    retried.current = true;
    void queryClient.invalidateQueries({ queryKey });
  }, [url, queryKey, queryClient]);
  const onLoad = useCallback(() => {
    retried.current = false;
  }, []);

  return useMemo(() => ({ onError, onLoad }), [onError, onLoad]);
}
