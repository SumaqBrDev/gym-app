import { useTranslation } from "react-i18next";
import { Navigate, NavLink, Route, Routes } from "react-router";
import { Button } from "../../shared/ui/Button";
import { useSignOut } from "../auth/useSignOut";
import { GymCreatePage } from "./GymCreatePage";
import { GymEditPage } from "./GymEditPage";
import { GymListPage } from "./GymListPage";

const navLinkClass = ({ isActive }: { isActive: boolean }) =>
  `inline-flex min-h-12 items-center border-b-2 px-gutter-xs text-body-md font-label ${
    isActive ? "border-light-primary text-light-primary" : "border-transparent text-light-on-surface-variant hover:text-light-on-surface"
  }`;

/** Landing for `/platform`; the dashboard metrics arrive with their own slice. */
function DashboardLanding() {
  const { t } = useTranslation();

  return (
    <section className="flex flex-col gap-gutter-md">
      <h1 className="font-headline text-headline-lg text-light-primary">{t("platform.title")}</h1>
      <p className="text-body-md text-light-on-surface-variant">{t("platform.placeholder")}</p>
    </section>
  );
}

/** Shell for `/platform/*`: header with sign-out, section navigation and the platform pages. */
export default function PlatformHome() {
  const { t } = useTranslation();
  const signOut = useSignOut();

  return (
    <div className="min-h-screen bg-light-background">
      <header className="border-b border-light-outline-variant bg-light-surface-container-lowest">
        <div className="mx-auto flex max-w-5xl flex-wrap items-center justify-between gap-x-gutter-lg px-page-margin">
          <span className="font-headline text-headline-md text-light-primary">{t("app.name")}</span>
          <nav aria-label={t("platform.nav.label")} className="order-last flex w-full gap-gutter-md md:order-none md:w-auto">
            <NavLink to="/platform" end className={navLinkClass}>
              {t("platform.nav.dashboard")}
            </NavLink>
            <NavLink to="/platform/gyms" className={navLinkClass}>
              {t("platform.nav.gyms")}
            </NavLink>
          </nav>
          <Button variant="secondary" onClick={() => void signOut()}>
            {t("common.signOut")}
          </Button>
        </div>
      </header>
      <main className="mx-auto max-w-5xl px-page-margin py-gutter-xl">
        <Routes>
          <Route index element={<DashboardLanding />} />
          <Route path="gyms" element={<GymListPage />} />
          <Route path="gyms/new" element={<GymCreatePage />} />
          <Route path="gyms/:id" element={<GymEditPage />} />
          <Route path="*" element={<Navigate to="/platform" replace />} />
        </Routes>
      </main>
    </div>
  );
}
