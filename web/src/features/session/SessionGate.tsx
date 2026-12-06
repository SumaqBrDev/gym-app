import { lazy, Suspense, useEffect } from "react";
import { useTranslation } from "react-i18next";
import { Navigate, Route, Routes } from "react-router";
import { useGetMe } from "../../shared/api/generated/identity/identity";
import { ApiError } from "../../shared/api/mutator";
import { Button } from "../../shared/ui/Button";
import { Screen } from "../../shared/ui/Screen";
import { useSignOut } from "../auth/useSignOut";
import { BlockedScreen, type BlockedCode } from "./BlockedScreen";
import { ChangePasswordScreen } from "./ChangePasswordScreen";
import { MobileOnlyScreen } from "./MobileOnlyScreen";

// Each role tree is its own chunk (design D14).
const PlatformHome = lazy(() => import("../platform/PlatformHome"));
const AdminHome = lazy(() => import("../admin/AdminHome"));

const BLOCKED_CODES: readonly string[] = ["GYM_INACTIVE", "GYM_EXPIRED", "USER_DISABLED"];
const MAX_RETRIES = 2;

/** Only transient failures (network, 5xx) are retried; 4xx answers are final. */
function shouldRetry(failureCount: number, error: unknown): boolean {
  const transient = error instanceof ApiError && (error.status === 0 || error.status >= 500);
  return transient && failureCount < MAX_RETRIES;
}

/** Resolves `GET /me` and decides what the signed-in user sees: blocked, forced password change, role area or mobile-only. */
export function SessionGate() {
  const { t, i18n } = useTranslation();
  const signOut = useSignOut();
  const { data: me, error, refetch } = useGetMe({ query: { retry: shouldRetry } });
  const apiError = error instanceof ApiError ? error : null;
  const unauthenticated = apiError?.status === 401;
  const locale = me?.locale;

  useEffect(() => {
    if (unauthenticated) void signOut();
  }, [unauthenticated, signOut]);

  useEffect(() => {
    if (locale && i18n.language !== locale) {
      void i18n.changeLanguage(locale);
      document.documentElement.lang = locale;
    }
  }, [locale, i18n]);

  if (apiError?.code === "PASSWORD_CHANGE_REQUIRED") return <ChangePasswordScreen />;
  if (apiError && BLOCKED_CODES.includes(apiError.code)) return <BlockedScreen code={apiError.code as BlockedCode} />;

  if (error) {
    if (unauthenticated) return <Screen title={t("common.loading")} />;
    return (
      <Screen title={t("app.name")}>
        <p role="alert" className="text-body-md text-light-error">
          {t([`errors.${apiError?.code ?? "UNKNOWN"}`, "errors.UNKNOWN"])}
        </p>
        <Button onClick={() => void refetch()}>{t("common.retry")}</Button>
      </Screen>
    );
  }

  if (!me) return <Screen title={t("common.loading")} />;
  if (me.flags?.mustChangePassword) return <ChangePasswordScreen />;

  if (me.role === "SUPERADMIN") return <RoleRoutes home="/platform" />;
  if (me.role === "GYM_ADMIN") return <RoleRoutes home="/admin" />;
  return <MobileOnlyScreen />;
}

/** Route tree for one role: its own area plus a redirect of everything else to its home. */
function RoleRoutes({ home }: Readonly<{ home: "/platform" | "/admin" }>) {
  const { t } = useTranslation();
  const area = home === "/platform" ? <PlatformHome /> : <AdminHome />;

  return (
    <Suspense fallback={<Screen title={t("common.loading")} />}>
      <Routes>
        <Route path={`${home}/*`} element={area} />
        <Route path="*" element={<Navigate to={home} replace />} />
      </Routes>
    </Suspense>
  );
}
