import { useListUsers } from "../../../shared/api/generated/identity/identity";

const REFRESH_MS = 60_000;

/** Members awaiting approval: the total, and whether it could not be read (so the badge can say so instead of showing 0). */
export function usePendingRegistrations(): { count: number; isError: boolean } {
  const { data, isError } = useListUsers({ role: "MEMBER", status: "AWAITING_APPROVAL", limit: 1 }, { query: { refetchInterval: REFRESH_MS } });
  return { count: data?.total ?? 0, isError: isError && data === undefined };
}
