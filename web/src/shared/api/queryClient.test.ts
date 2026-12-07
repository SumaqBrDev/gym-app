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

    expect(refetch).toHaveBeenCalledWith({ queryKey: getGetMeQueryKey() }, { cancelRefetch: false });
  });

  it("re-reads /me when a mutation is refused because the gym expired", async () => {
    const { client, refetch } = clientWithMeSpy();

    await client.getMutationCache().build(client, { mutationFn: () => Promise.reject(problem(403, "GYM_EXPIRED")) }).execute(undefined).catch(() => undefined);

    expect(refetch).toHaveBeenCalledWith({ queryKey: getGetMeQueryKey() }, { cancelRefetch: false });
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

  it("re-reads /me once, not once per request, when several requests are blocked together", async () => {
    const client = createQueryClient();
    let meFetches = 0;
    client.setQueryDefaults(getGetMeQueryKey(), {
      queryFn: () => {
        meFetches += 1;
        return new Promise((resolve) => setTimeout(() => resolve({}), 20));
      },
    });
    client.setQueryData(getGetMeQueryKey(), {});

    await Promise.all(
      [1, 2, 3, 4].map((n) => client.fetchQuery({ queryKey: ["users", n], queryFn: () => Promise.reject(problem(403, "GYM_EXPIRED")) }).catch(() => undefined)),
    );
    await client.isFetching({ queryKey: getGetMeQueryKey() });
    await vi.waitFor(() => expect(client.isFetching()).toBe(0));

    expect(meFetches).toBe(1);
  });

  it("re-reads /me when the account must change its password", async () => {
    const { client, refetch } = clientWithMeSpy();

    await client.fetchQuery({ queryKey: ["users"], queryFn: () => Promise.reject(problem(403, "PASSWORD_CHANGE_REQUIRED")) }).catch(() => undefined);

    expect(refetch).toHaveBeenCalled();
  });

  it("retries only transient failures by default, so a 4xx blocked answer is not delayed", () => {
    const retry = createQueryClient().getDefaultOptions().queries?.retry as (count: number, error: unknown) => boolean;

    expect(retry(0, problem(403, "GYM_EXPIRED"))).toBe(false);
    expect(retry(0, problem(500, "INTERNAL_ERROR"))).toBe(true);
    expect(retry(0, problem(0, "NETWORK"))).toBe(true);
    expect(retry(2, problem(500, "INTERNAL_ERROR"))).toBe(false);
  });
});
