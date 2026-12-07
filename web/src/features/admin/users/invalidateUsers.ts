import type { QueryClient } from "@tanstack/react-query";
import { getGetUserQueryKey, getListUsersQueryKey } from "../../../shared/api/generated/identity/identity";

/** Refreshes every cached user list and, when given, one user's detail. */
export function invalidateUsers(queryClient: QueryClient, userId?: string): Promise<unknown> {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: getListUsersQueryKey() }),
    ...(userId ? [queryClient.invalidateQueries({ queryKey: getGetUserQueryKey(userId) })] : []),
  ]);
}
