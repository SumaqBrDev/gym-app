import { useAuth } from "@clerk/react";
import { useQueryClient } from "@tanstack/react-query";
import { useEffect } from "react";
import { useTranslation } from "react-i18next";
import { useSearchParams } from "react-router";
import { resolveLanguage } from "./i18n";
import { LoginForm } from "./features/auth/LoginForm";
import { SessionGate } from "./features/session/SessionGate";
import { Screen } from "./shared/ui/Screen";

/** Query-string notices the login form can show after a forced sign-out. */
const NOTICES: Record<string, "passwordChanged" | "unsupported" | undefined> = {
  "password-changed": "passwordChanged",
  unsupported: "unsupported",
};

/** Top-level gate: loading, login, or the signed-in session (role-based routes). */
export function App() {
  const { t, i18n } = useTranslation();
  const { isLoaded, isSignedIn } = useAuth();
  const [params] = useSearchParams();
  const queryClient = useQueryClient();

  // Never let the next user see the previous user's cached data or language.
  useEffect(() => {
    if (!isLoaded || isSignedIn) return;
    queryClient.clear();
    const browserLanguage = resolveLanguage(navigator.languages);
    document.documentElement.lang = browserLanguage;
    if (i18n.language !== browserLanguage) void i18n.changeLanguage(browserLanguage);
  }, [isLoaded, isSignedIn, queryClient, i18n]);

  if (!isLoaded) return <Screen title={t("common.loading")} />;
  if (!isSignedIn) return <LoginForm notice={NOTICES[params.get("notice") ?? ""]} />;
  return <SessionGate />;
}
