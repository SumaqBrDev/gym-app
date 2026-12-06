import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { renderHook } from "@testing-library/react";
import type { ReactNode } from "react";
import { describe, expect, it, vi } from "vitest";
import { useSignedUrlRefreshOnError } from "./useSignedUrlRefreshOnError";

const KEY = ["/exercises", "e1"] as const;

function setup(initialUrl: string | null | undefined) {
  const queryClient = new QueryClient();
  const invalidate = vi.spyOn(queryClient, "invalidateQueries").mockResolvedValue();
  const wrapper = ({ children }: { children: ReactNode }) => <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>;
  const hook = renderHook(({ url }) => useSignedUrlRefreshOnError(url, KEY), { wrapper, initialProps: { url: initialUrl } });
  return { ...hook, invalidate };
}

describe("useSignedUrlRefreshOnError", () => {
  it("invalidates the given query once per URL, however many times the media fails", () => {
    const { result, invalidate } = setup("https://cdn.test/a?sig=1");
    result.current();
    result.current();
    expect(invalidate).toHaveBeenCalledTimes(1);
    expect(invalidate).toHaveBeenCalledWith({ queryKey: KEY });
  });

  it("retries again once the URL has changed", () => {
    const { result, rerender, invalidate } = setup("https://cdn.test/a?sig=1");
    result.current();
    rerender({ url: "https://cdn.test/a?sig=2" });
    result.current();
    expect(invalidate).toHaveBeenCalledTimes(2);
  });

  it("does nothing without a URL", () => {
    const { result, invalidate } = setup(null);
    result.current();
    expect(invalidate).not.toHaveBeenCalled();
  });
});
