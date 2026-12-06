import { useAuth } from "@clerk/react";
import { useQueryClient } from "@tanstack/react-query";
import { useEffect } from "react";
import { useTranslation } from "react-i18next";
import { useSearchParams } from "react-router";
import { LoginForm } from "./features/auth/LoginForm";
import { SessionGate } from "./features/session/SessionGate";
import { Screen } from "./shared/ui/Screen";

/** Top-level gate: loading, login, or the signed-in session (role-based routes). */
export function App() {
  const { t } = useTranslation();
  const { isLoaded, isSignedIn } = useAuth();
  const [params] = useSearchParams();
  const queryClient = useQueryClient();

  // Never let the next user see the previous user's cached data.
  useEffect(() => {
    if (isLoaded && !isSignedIn) queryClient.clear();
  }, [isLoaded, isSignedIn, queryClient]);

  if (!isLoaded) return <Screen title={t("common.loading")} />;
  if (!isSignedIn) return <LoginForm notice={params.get("notice") === "password-changed" ? "passwordChanged" : undefined} />;
  return <SessionGate />;
}
