import { useId, useState, type ReactNode } from "react";
import { useTranslation } from "react-i18next";
import { Link } from "react-router";
import { useGetPlatformDashboard } from "../../shared/api/generated/platform/platform";
import { Button } from "../../shared/ui/Button";
import { errorCodeOf } from "../../shared/api/apiErrors";
import { CreateGymAdminDialog, type GymRef } from "./CreateGymAdminButton";

/** Formats a calendar day (`YYYY-MM-DD`) for display only; a malformed value is shown as received. The backend owns every expiry decision. */
function formatDay(day: string, language: string): string {
  const date = new Date(`${day}T00:00:00Z`);
  return Number.isNaN(date.getTime()) ? day : new Intl.DateTimeFormat(language, { dateStyle: "medium", timeZone: "UTC" }).format(date);
}

/** Titled region; the heading names it for assistive technology. */
function Panel({ title, children }: Readonly<{ title: string; children: ReactNode }>) {
  const id = useId();
  return (
    <section aria-labelledby={id} className="flex flex-col gap-gutter-sm">
      <h2 id={id} className="font-headline text-headline-md text-light-on-surface">{title}</h2>
      {children}
    </section>
  );
}

function Stats({ items }: Readonly<{ items: ReadonlyArray<readonly [string, number]> }>) {
  return (
    <dl className="grid grid-cols-2 gap-gutter-sm md:grid-cols-5">
      {items.map(([label, value]) => (
        <div key={label} className="flex flex-col gap-gutter-xs rounded-md bg-light-surface-container-low p-gutter-md">
          <dt className="text-body-sm text-light-on-surface-variant">{label}</dt>
          <dd className="font-headline text-headline-lg text-light-primary">{value}</dd>
        </div>
      ))}
    </dl>
  );
}

/** `/platform`: platform-wide gym and user counts, members per gym and the gyms about to expire. */
export function DashboardPage() {
  const { t, i18n } = useTranslation();
  const { data, error, refetch } = useGetPlatformDashboard();
  // Held at page level: a background refetch that drops the row must not unmount an open dialog.
  const [adminGym, setAdminGym] = useState<GymRef | null>(null);
  const code = errorCodeOf(error);

  let body: ReactNode;
  if (data) {
    const { gyms, users } = data;
    body = (
      <>
        <Panel title={t("platform.dashboard.gyms")}>
          <Stats
            items={[
              [t("platform.dashboard.total"), gyms.total],
              [t("platform.dashboard.active"), gyms.active],
              [t("platform.dashboard.inactive"), gyms.inactive],
              [t("platform.dashboard.expired"), gyms.expired],
              [t("platform.dashboard.expiringSoon"), gyms.expiringSoon],
            ]}
          />
        </Panel>
        <Panel title={t("platform.dashboard.users")}>
          <Stats
            items={[
              [t("platform.dashboard.gymAdmins"), users.gymAdmins],
              [t("platform.dashboard.trainers"), users.trainers],
              [t("platform.dashboard.members"), users.members],
            ]}
          />
        </Panel>
        <Panel title={t("platform.dashboard.expiringTitle")}>
          {data.expiringSoon.length === 0 ? (
            <p className="text-body-md text-light-on-surface-variant">{t("platform.dashboard.expiringEmpty")}</p>
          ) : (
            <ul className="divide-y divide-light-outline-variant border-y border-light-outline-variant">
              {data.expiringSoon.map((gym) => (
                <li key={gym.gymId} className="grid gap-gutter-sm py-gutter-md md:grid-cols-[1fr_auto] md:items-center md:gap-x-gutter-lg">
                  <div className="flex flex-col gap-gutter-xs">
                    <span className="text-title-md font-title text-light-on-surface">{gym.name}</span>
                    <span className="font-mono text-mono-sm text-light-on-surface-variant">{gym.code}</span>
                    <span className="text-body-md text-light-on-surface-variant">
                      {t("platform.dashboard.validUntil", { date: formatDay(gym.validUntil, i18n.language) })}
                    </span>
                    <span className="text-body-md font-label text-light-on-surface">
                      {gym.daysLeft === 0 ? t("platform.dashboard.today") : t("platform.dashboard.daysLeft", { count: gym.daysLeft })}
                    </span>
                    <span className="text-body-sm text-light-on-surface-variant">
                      {gym.adminUsernames.length > 0 ? gym.adminUsernames.join(", ") : t("platform.dashboard.noAdmin")}
                    </span>
                  </div>
                  <div className="flex items-center gap-gutter-sm">
                    <Link to={`/platform/gyms/${gym.gymId}`} aria-label={t("platform.gyms.edit", { name: gym.name })} className="inline-flex min-h-12 items-center rounded-md px-gutter-sm text-body-md font-label text-light-primary underline-offset-4 hover:underline">
                      {t("platform.gyms.editShort")}
                    </Link>
                    <Button type="button" variant="secondary" aria-label={t("platform.admins.createFor", { name: gym.name })} onClick={() => setAdminGym({ id: gym.gymId, name: gym.name })}>
                      {t("platform.admins.create")}
                    </Button>
                  </div>
                </li>
              ))}
            </ul>
          )}
        </Panel>
        <Panel title={t("platform.dashboard.membersByGym")}>
          {data.membersByGym.length === 0 ? (
            <p className="text-body-md text-light-on-surface-variant">{t("platform.dashboard.membersEmpty")}</p>
          ) : (
            <ul className="divide-y divide-light-outline-variant border-y border-light-outline-variant">
              {data.membersByGym.map((gym) => (
                <li key={gym.gymId} className="flex items-center justify-between gap-gutter-md py-gutter-sm">
                  <span className="text-body-md text-light-on-surface">{gym.name}</span>
                  <span className="font-mono text-mono-sm text-light-on-surface-variant">{gym.members}</span>
                </li>
              ))}
            </ul>
          )}
        </Panel>
      </>
    );
  } else if (code) {
    body = (
      <div className="flex flex-col items-start gap-gutter-md">
        <p role="alert" className="text-body-md text-light-error">{t([`errors.${code}`, "errors.UNKNOWN"])}</p>
        <Button type="button" onClick={() => void refetch()}>{t("common.retry")}</Button>
      </div>
    );
  } else {
    body = <p aria-busy="true">{t("common.loading")}</p>;
  }

  return (
    <section className="flex flex-col gap-gutter-lg">
      <h1 className="font-headline text-headline-lg text-light-primary">{t("platform.title")}</h1>
      {body}
      {adminGym ? <CreateGymAdminDialog key={adminGym.id} gym={adminGym} onClose={() => setAdminGym(null)} /> : null}
    </section>
  );
}
