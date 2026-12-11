import { useTranslation } from "react-i18next";
import { Navigate, NavLink, Route, Routes } from "react-router";
import { getGetMeQueryKey, useGetMe } from "../../shared/api/generated/identity/identity";
import { Button } from "../../shared/ui/Button";
import { useSignOut } from "../auth/useSignOut";
import { CreateExercisePage } from "./exercises/CreateExercisePage";
import { ExerciseDetailPage } from "./exercises/ExerciseDetailPage";
import { ExercisesPage } from "./exercises/ExercisesPage";
import { CreateProgramPage } from "./programs/CreateProgramPage";
import { EditProgramPage } from "./programs/EditProgramPage";
import { ProgramViewPage } from "./programs/ProgramViewPage";
import { SettingsPage } from "./SettingsPage";
import { useSignedUrlRefreshOnError } from "../../shared/media/useSignedUrlRefreshOnError";
import { UserDetailPage } from "./users/UserDetailPage";
import { usePendingRegistrations } from "./users/usePendingRegistrations";
import { UsersPage } from "./users/UsersPage";

const navLinkClass = ({ isActive }: { isActive: boolean }) =>
  `inline-flex min-h-12 items-center border-b-2 px-gutter-xs text-body-md font-label ${
    isActive ? "border-light-primary text-light-primary" : "border-transparent text-light-on-surface-variant hover:text-light-on-surface"
  }`;

/**
 * Shell for `/admin/*`: header with the gym's branding (logo when set, and name),
 * sign-out, section navigation and the gym admin pages.
 */
export default function AdminHome() {
  const { t } = useTranslation();
  const signOut = useSignOut();
  const { data: me } = useGetMe();
  const logo = useSignedUrlRefreshOnError(me?.gym?.logoUrl, getGetMeQueryKey());
  const { count: pending, isError: pendingFailed } = usePendingRegistrations();

  return (
    <div className="min-h-screen bg-light-background">
      <header className="border-b border-light-outline-variant bg-light-surface-container-lowest">
        <div className="mx-auto flex max-w-5xl flex-wrap items-center justify-between gap-x-gutter-lg px-page-margin">
          <span className="flex items-center gap-gutter-sm font-headline text-headline-md text-light-primary">
            {me?.gym?.logoUrl ? <img src={me.gym.logoUrl} onError={logo.onError} onLoad={logo.onLoad} alt={t("admin.logoAlt", { name: me.gym.name })} className="h-10 w-10 rounded-md object-contain" /> : null}
            {me?.gym?.name ?? t("app.name")}
          </span>
          <nav aria-label={t("admin.nav.label")} className="order-last flex w-full gap-gutter-md md:order-none md:w-auto">
            <NavLink to="/admin/members" className={navLinkClass}>
              {t("admin.nav.members")}
              {pending > 0 || pendingFailed ? (
                <>
                  <span aria-hidden="true" title={pendingFailed ? t("admin.nav.pendingUnavailable") : undefined} className="ml-gutter-xs rounded-full bg-light-primary px-gutter-xs text-body-sm text-light-on-primary">{pendingFailed ? "?" : pending}</span>
                  <span className="sr-only">{`, ${pendingFailed ? t("admin.nav.pendingUnavailable") : t("admin.nav.pending", { count: pending })}`}</span>
                </>
              ) : null}
            </NavLink>
            <NavLink to="/admin/trainers" className={navLinkClass}>
              {t("admin.nav.trainers")}
            </NavLink>
            <NavLink to="/admin/exercises" className={navLinkClass}>
              {t("admin.nav.exercises")}
            </NavLink>
            <NavLink to="/admin/settings" className={navLinkClass}>
              {t("admin.nav.settings")}
            </NavLink>
          </nav>
          <Button type="button" variant="secondary" onClick={() => void signOut()}>
            {t("common.signOut")}
          </Button>
        </div>
      </header>
      <main className="mx-auto max-w-5xl px-page-margin py-gutter-xl">
        <Routes>
          <Route path="members" element={<UsersPage role="MEMBER" />} />
          <Route path="members/:id" element={<UserDetailPage role="MEMBER" />} />
          <Route path="members/:id/programs/new" element={<CreateProgramPage />} />
          <Route path="members/:id/programs/:programId" element={<ProgramViewPage />} />
          <Route path="members/:id/programs/:programId/edit" element={<EditProgramPage />} />
          <Route path="trainers" element={<UsersPage role="TRAINER" />} />
          <Route path="trainers/:id" element={<UserDetailPage role="TRAINER" />} />
          <Route path="exercises" element={<ExercisesPage />} />
          <Route path="exercises/new" element={<CreateExercisePage />} />
          <Route path="exercises/:id" element={<ExerciseDetailPage />} />
          <Route path="settings" element={<SettingsPage />} />
          <Route path="*" element={<Navigate to="/admin/members" replace />} />
        </Routes>
      </main>
    </div>
  );
}
