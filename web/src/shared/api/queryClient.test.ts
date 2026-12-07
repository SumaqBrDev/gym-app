import { describe, expect, it, vi } from "vitest";
import { getGetMeQueryKey } from "./generated/identity/identity";
import { ApiError } from "./mutator";
import { createQueryClient } from "./queryClient";

function problem(status: number, code: string) {
  return new ApiError({ status, code, title: code });
}

function clientWithMeSpy() {
  const client = createQueryClient();
  const refetch = vi.spyOn(client, "refetchQueries").mockResolvedValue();
  return { client, refetch };
}

describe("createQueryClient blocked-account handling", () => {
  it.each(["GYM_INACTIVE", "GYM_EXPIRED", "USER_DISABLED"])("re-reads /me when a query is refused with %s", async (code) => {
    const { client, refetch } = clientWithMeSpy();

    await client.fetchQuery({ queryKey: ["users"], queryFn: () => Promise.reject(problem(403, code)), retry: false }).catch(() => undefined);

    expect(refetch).toHaveBeenCalledWith({ queryKey: getGetMeQueryKey() });
  });

  it("re-reads /me when a mutation is refused because the gym expired", async () => {
    const { client, refetch } = clientWithMeSpy();

    await client.getMutationCache().build(client, { mutationFn: () => Promise.reject(problem(403, "GYM_EXPIRED")) }).execute(undefined).catch(() => undefined);

    expect(refetch).toHaveBeenCalledWith({ queryKey: getGetMeQueryKey() });
  });

  it("does not loop when /me itself is the blocked request", async () => {
    const { client, refetch } = clientWithMeSpy();

    await client.fetchQuery({ queryKey: getGetMeQueryKey(), queryFn: () => Promise.reject(problem(403, "GYM_EXPIRED")), retry: false }).catch(() => undefined);

    expect(refetch).not.toHaveBeenCalled();
  });

  it.each([[403, "FORBIDDEN"], [404, "NOT_FOUND"], [403, "MEMBERSHIP_EXPIRED"], [500, "INTERNAL_ERROR"]])("ignores %i %s", async (status, code) => {
    const { client, refetch } = clientWithMeSpy();

    await client.fetchQuery({ queryKey: ["users"], queryFn: () => Promise.reject(problem(status, code)), retry: false }).catch(() => undefined);

    expect(refetch).not.toHaveBeenCalled();
  });
});
