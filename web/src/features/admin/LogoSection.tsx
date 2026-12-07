import { useQueryClient } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { errorCodeOf } from "../../shared/api/apiErrors";
import { getGetMeQueryKey } from "../../shared/api/generated/identity/identity";
import { useUpdateMyGym } from "../../shared/api/generated/tenancy/tenancy";
import { MediaPicker } from "../../shared/media/MediaPicker";
import { useSignedUrlRefreshOnError } from "../../shared/media/useSignedUrlRefreshOnError";

/** The gym admin's logo: shows the current one (signed URL from `/me`) and uploads a replacement, then links it to the gym and refreshes `/me`. */
export function LogoSection({ name, logoUrl }: Readonly<{ name: string; logoUrl?: string | null }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const mutation = useUpdateMyGym({ mutation: { onSuccess: () => queryClient.invalidateQueries({ queryKey: getGetMeQueryKey() }) } });
  const errorCode = errorCodeOf(mutation.error);
  const logo = useSignedUrlRefreshOnError(logoUrl, getGetMeQueryKey());

  return (
    <section aria-labelledby="logo-heading" className="flex flex-col gap-gutter-sm">
      <h2 id="logo-heading" className="font-headline text-headline-md text-light-on-surface">{t("admin.settings.logo.title")}</h2>
      {logoUrl ? (
        <img src={logoUrl} onError={logo.onError} onLoad={logo.onLoad} alt={t("admin.logoAlt", { name })} className="h-24 w-24 rounded-md border border-light-outline-variant object-contain" />
      ) : (
        <p className="text-body-md text-light-on-surface-variant">{t("admin.settings.logo.none")}</p>
      )}
      <MediaPicker
        label={t("admin.settings.logo.choose")}
        hint={t("admin.settings.logo.hint")}
        purpose="GYM_LOGO"
        disabled={mutation.isPending}
        onStart={() => mutation.reset()}
        onUploaded={(logoMediaId) => mutation.mutate({ data: { logoMediaId } })}
      />
      {errorCode ? <p role="alert" className="text-body-md text-light-error">{t([`errors.${errorCode}`, "errors.UNKNOWN"])}</p> : null}
      <div role="status" className="text-body-md text-light-on-surface">{mutation.isSuccess ? t("admin.settings.logo.saved") : null}</div>
    </section>
  );
}
