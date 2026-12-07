import type { QueryClient } from "@tanstack/react-query";
import { getListPlatformExercisesQueryKey } from "../../../shared/api/generated/platform/platform";

/** Refreshes every cached page of the global catalog. */
export function invalidatePlatformExercises(queryClient: QueryClient): Promise<void> {
  return queryClient.invalidateQueries({ queryKey: getListPlatformExercisesQueryKey() });
}
