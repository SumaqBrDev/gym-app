import { useGetMe } from "../../../shared/api/generated/identity/identity";

/** The signed-in gym's IANA time zone, or undefined while /me is loading or failed (callers then use the browser's zone). */
export function useGymTimeZone(): string | undefined {
  const { data } = useGetMe();
  return data?.gym?.timezone;
}
