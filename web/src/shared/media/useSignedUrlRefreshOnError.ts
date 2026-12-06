import { useQueryClient, type QueryKey } from "@tanstack/react-query";
import { useCallback, useRef } from "react";

/**
 * Handler for the `onError` of an `<img>` or `<video>` showing signed media. Signed URLs expire, so a load failure
 * invalidates the query that carries the URL to get a fresh one. It retries at most once per URL, so media that
 * is really gone never loops.
 */
export function useSignedUrlRefreshOnError(url: string | null | undefined, queryKey: QueryKey): () => void {
  const queryClient = useQueryClient();
  const retried = useRef<string | null>(null);

  return useCallback(() => {
    if (!url || retried.current === url) return;
    retried.current = url;
    void queryClient.invalidateQueries({ queryKey });
  }, [url, queryKey, queryClient]);
}
