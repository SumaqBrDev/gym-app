import { useQueryClient } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { errorCodeOf } from "../../shared/api/apiErrors";
import { getGetMyGymQueryKey, useGetMyGym, useUpdateMyGym } from "../../shared/api/generated/tenancy/tenancy";

/** The gym admin's switch for member self-registration: saved as soon as it is toggled; turning it off keeps every existing request and user. */
export function SelfRegistrationSection() {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const { data: gym, error: loadError } = useGetMyGym();
  const mutation = useUpdateMyGym({
    mutation: { onSuccess: (updated) => queryClient.setQueryData(getGetMyGymQueryKey(), updated) },
  });
  const errorCode = errorCodeOf(mutation.error ?? loadError) ?? (loadError ? "UNKNOWN" : undefined);

  return (
    <section aria-labelledby="self-registration-heading" className="flex flex-col gap-gutter-sm">
      <h2 id="self-registration-heading" className="font-headline text-headline-md text-light-on-surface">{t("admin.settings.selfRegistration.title")}</h2>
      {gym ? (
        <label className="flex min-h-12 items-center gap-gutter-sm text-body-md text-light-on-surface">
          <input
            type="checkbox"
            checked={gym.memberSelfRegistration}
            disabled={mutation.isPending}
            onChange={(event) => mutation.mutate({ data: { memberSelfRegistration: event.target.checked } })}
          />
          {t("admin.settings.selfRegistration.label")}
        </label>
      ) : loadError ? null : (
        <p aria-busy="true" className="text-body-md text-light-on-surface-variant">{t("common.loading")}</p>
      )}
      <p className="text-body-sm text-light-on-surface-variant">{t("admin.settings.selfRegistration.hint")}</p>
      {errorCode ? <p role="alert" className="text-body-md text-light-error">{t([`errors.${errorCode}`, "errors.UNKNOWN"])}</p> : null}
      <div role="status" className="text-body-md text-light-on-surface">{mutation.isSuccess ? t("admin.settings.selfRegistration.saved") : null}</div>
    </section>
  );
}
