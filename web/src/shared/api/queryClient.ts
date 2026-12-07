import { MutationCache, QueryCache, QueryClient } from "@tanstack/react-query";
import { SESSION_REFRESH_CODES, shouldRetry } from "./apiErrors";
import { getGetMeQueryKey } from "./generated/identity/identity";
import { ApiError } from "./mutator";

/**
 * The app's query client. When any request is refused because the gym was suspended or expired, or the user was
 * disabled, or must change their password, while the session is open, `/me` is read again: the session gate then replaces the screen with the
 * blocked one instead of leaving a generic error on whatever page the user was using.
 */
export function createQueryClient(): QueryClient {
  const client: QueryClient = new QueryClient({
    defaultOptions: { queries: { retry: shouldRetry } },
    queryCache: new QueryCache({
      onError: (error, query) => {
        // `/me` failing is already what the gate reads; refetching it from here would loop.
        if (query.queryKey[0] !== getGetMeQueryKey()[0]) refreshSession(client, error);
      },
    }),
    mutationCache: new MutationCache({ onError: (error) => refreshSession(client, error) }),
  });
  return client;
}

function refreshSession(client: QueryClient, error: unknown): void {
  if (error instanceof ApiError && SESSION_REFRESH_CODES.includes(error.code)) {
    void client.refetchQueries({ queryKey: getGetMeQueryKey() }, { cancelRefetch: false });
  }
}
