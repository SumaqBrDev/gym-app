import { useQueryClient } from "@tanstack/react-query";
import { useCallback, useRef } from "react";
import { getGetMeQueryKey } from "../../shared/api/generated/identity/identity";

/**
 * Handler for the `onError` of an `<img>` showing the gym logo. The logo URL is signed and expires, so a load
 * failure refreshes `/me` for a new one. It retries at most once per URL, so a logo that is really gone never loops.
 */
export function useLogoRefreshOnError(logoUrl: string | null | undefined): () => void {
  const queryClient = useQueryClient();
  const retried = useRef<string | null>(null);

  return useCallback(() => {
    if (!logoUrl || retried.current === logoUrl) return;
    retried.current = logoUrl;
    void queryClient.invalidateQueries({ queryKey: getGetMeQueryKey() });
  }, [logoUrl, queryClient]);
}
