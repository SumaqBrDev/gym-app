import { useQueryClient } from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { Link, useLocation } from "react-router";
import type { Gym } from "../../shared/api/generated/model";
import { getGetGymQueryKey, getListGymsQueryKey, useActivateGym, useDeactivateGym, useListGyms } from "../../shared/api/generated/platform/platform";
import { Button } from "../../shared/ui/Button";
import { LinkButton } from "../../shared/ui/LinkButton";
import { errorCodeOf } from "../../shared/api/apiErrors";

/** Formats a calendar day (`YYYY-MM-DD`) for display only; the backend owns every expiry decision. */
function formatDay(day: string, language: string): string {
  return new Intl.DateTimeFormat(language, { dateStyle: "medium", timeZone: "UTC" }).format(new Date(`${day}T00:00:00Z`));
}

/** One gym row with an inline activate/deactivate confirmation: focus moves to Confirm, Escape cancels. */
function GymRow({ gym }: Readonly<{ gym: Gym }>) {
  const { t, i18n } = useTranslation();
  const queryClient = useQueryClient();
  const [confirming, setConfirming] = useState(false);
  const confirmRef = useRef<HTMLButtonElement>(null);
  const triggerRef = useRef<HTMLButtonElement>(null);
  const activating = gym.status === "INACTIVE";
  const options = {
    mutation: {
      onSuccess: () =>
        Promise.all([
          queryClient.invalidateQueries({ queryKey: getListGymsQueryKey() }),
          queryClient.invalidateQueries({ queryKey: getGetGymQueryKey(gym.id) }),
        ]),
    },
  };
  const activate = useActivateGym(options);
  const deactivate = useDeactivateGym(options);
  const mutation = activating ? activate : deactivate;
  const code = errorCodeOf(mutation.error);

  useEffect(() => {
    if (confirming) confirmRef.current?.focus();
  }, [confirming]);

  function close() {
    setConfirming(false);
    triggerRef.current?.focus();
  }

  return (
    <li className="grid gap-gutter-sm py-gutter-md md:grid-cols-[1fr_auto_auto] md:items-center md:gap-x-gutter-lg">
      <div className="flex flex-col gap-gutter-xs">
        <span className="text-title-md font-title text-light-on-surface">{gym.name}</span>
        <span className="font-mono text-mono-sm text-light-on-surface-variant">{gym.code}</span>
      </div>
      <div className="flex flex-wrap items-center gap-gutter-sm">
        <span className={`rounded-sm px-gutter-sm py-gutter-xs text-label-sm ${activating ? "bg-light-surface-container-high text-light-on-surface-variant" : "bg-light-secondary-container text-light-on-secondary-container"}`}>
          {t(`platform.gyms.status.${gym.status}`)}
        </span>
        <span className="text-body-md text-light-on-surface-variant">{t("platform.gyms.validUntil", { date: formatDay(gym.validUntil, i18n.language) })}</span>
      </div>
      <div className="flex items-center gap-gutter-sm">
        <Link to={`/platform/gyms/${gym.id}`} aria-label={t("platform.gyms.edit", { name: gym.name })} className="inline-flex min-h-12 items-center rounded-md px-gutter-sm text-body-md font-label text-light-primary underline-offset-4 hover:underline">
          {t("platform.gyms.editShort")}
        </Link>
        <Button ref={triggerRef} variant="secondary" aria-label={t(`platform.gyms.${activating ? "activate" : "deactivate"}`, { name: gym.name })} onClick={() => { mutation.reset(); setConfirming(true); }}>
          {t(`platform.gyms.${activating ? "activateShort" : "deactivateShort"}`)}
        </Button>
      </div>
      {confirming ? (
        <div role="group" aria-label={gym.name} onKeyDown={(event) => event.key === "Escape" && close()} className="flex flex-col gap-gutter-sm rounded-md bg-light-surface-container-low p-gutter-md md:col-span-3">
          <p className="text-body-md text-light-on-surface">{t(`platform.gyms.${activating ? "confirmActivate" : "confirmDeactivate"}`, { name: gym.name })}</p>
          <div className="flex gap-gutter-sm">
            <Button ref={confirmRef} disabled={mutation.isPending} onClick={() => mutation.mutate({ id: gym.id }, { onSuccess: close })}>
              {t("platform.gyms.confirm")}
            </Button>
            <Button variant="secondary" onClick={close}>{t("common.cancel")}</Button>
          </div>
          {code ? <p role="alert" className="text-body-md text-light-error">{t([`errors.${code}`, "errors.UNKNOWN"])}</p> : null}
        </div>
      ) : null}
    </li>
  );
}

/** `/platform/gyms`: every gym with its status and valid-until day, plus create, edit and activation actions. */
export function GymListPage() {
  const { t } = useTranslation();
  const { data, error, refetch } = useListGyms();
  const code = errorCodeOf(error);
  const location = useLocation();
  const headingRef = useRef<HTMLHeadingElement>(null);
  const savedBefore = (location.state as { saved?: boolean } | null)?.saved === true;

  // After a successful create/edit save the form unmounts: move focus to the heading so the context change is announced.
  useEffect(() => {
    if (savedBefore) headingRef.current?.focus();
  }, [savedBefore]);

  return (
    <section className="flex flex-col gap-gutter-lg">
      <div className="flex flex-wrap items-center justify-between gap-gutter-md">
        <h1 ref={headingRef} tabIndex={-1} className="font-headline text-headline-lg text-light-primary focus:outline-none">
          {t("platform.gyms.title")}
        </h1>
        <LinkButton to="/platform/gyms/new">{t("platform.gyms.new")}</LinkButton>
      </div>
      {!data && code ? (
        <div className="flex flex-col items-start gap-gutter-md">
          <p role="alert" className="text-body-md text-light-error">{t([`errors.${code}`, "errors.UNKNOWN"])}</p>
          <Button onClick={() => void refetch()}>{t("common.retry")}</Button>
        </div>
      ) : null}
      {!data && !code ? <p aria-busy="true">{t("common.loading")}</p> : null}
      {data && data.items.length === 0 ? <p className="text-body-md text-light-on-surface-variant">{t("platform.gyms.empty")}</p> : null}
      {data && data.items.length > 0 ? (
        <ul className="divide-y divide-light-outline-variant border-y border-light-outline-variant">
          {data.items.map((gym) => (
            <GymRow key={gym.id} gym={gym} />
          ))}
        </ul>
      ) : null}
    </section>
  );
}
