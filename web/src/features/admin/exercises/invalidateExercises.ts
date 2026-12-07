import type { QueryClient } from "@tanstack/react-query";

/** Refreshes every cached exercise query (lists and details): they all live under the `/exercises` key. */
export function invalidateExercises(queryClient: QueryClient): Promise<void> {
  return queryClient.invalidateQueries({ predicate: ({ queryKey }) => typeof queryKey[0] === "string" && queryKey[0].startsWith("/exercises") });
}
