import type { QueryClient } from "@tanstack/react-query";
import { getGetMemberProgramQueryKey, getListMemberProgramsQueryKey } from "../../../shared/api/generated/programs/programs";

/** Refreshes a member's program list and, when given, one program's view. */
export function invalidatePrograms(queryClient: QueryClient, memberId: string, programId?: string): Promise<unknown> {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: getListMemberProgramsQueryKey(memberId) }),
    ...(programId ? [queryClient.invalidateQueries({ queryKey: getGetMemberProgramQueryKey(memberId, programId) })] : []),
  ]);
}
