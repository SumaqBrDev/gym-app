import { useListUsers } from "../../../shared/api/generated/identity/identity";

/** How many self-registered members await approval; 0 while loading or when the count cannot be read (the queue itself shows the error). */
export function usePendingRegistrations(): number {
  const { data } = useListUsers({ role: "MEMBER", status: "AWAITING_APPROVAL", limit: 1 });
  return data?.total ?? 0;
}
