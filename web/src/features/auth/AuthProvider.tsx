import { ClerkProvider, useAuth } from "@clerk/react";
import { useLayoutEffect, type ReactNode } from "react";
import { configureApi } from "../../shared/api/mutator";

/** Returns the Clerk publishable key or fails loudly: the app cannot sign anyone in without it. */
export function requirePublishableKey(value: string | undefined): string {
  if (!value || value.trim() === "") {
    throw new Error("Missing VITE_CLERK_PUBLISHABLE_KEY. Set it in web/.env.local (see web/README.md).");
  }
  return value;
}

/**
 * Points the API client at the Clerk session token. A layout effect runs before any query effect,
 * so the first request of the tree already carries the token provider.
 */
export function ApiTokenBridge() {
  const { getToken } = useAuth();

  useLayoutEffect(() => {
    configureApi({ getToken: () => getToken() });
  }, [getToken]);

  return null;
}

/** Clerk provider plus the API token bridge. */
export function AuthProvider({ children }: Readonly<{ children: ReactNode }>) {
  return (
    <ClerkProvider publishableKey={requirePublishableKey(import.meta.env.VITE_CLERK_PUBLISHABLE_KEY)}>
      <ApiTokenBridge />
      {children}
    </ClerkProvider>
  );
}
