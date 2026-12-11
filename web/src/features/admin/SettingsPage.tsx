import { useQueryClient } from "@tanstack/react-query";
import { useState, type SubmitEvent } from "react";
import { useTranslation } from "react-i18next";
import { getGetMeQueryKey, useGetMe } from "../../shared/api/generated/identity/identity";
import type { GymLanguage, UpdateOwnGymRequest } from "../../shared/api/generated/model";
import { useUpdateMyGym } from "../../shared/api/generated/tenancy/tenancy";
import { Button } from "../../shared/ui/Button";
import { SelectField } from "../../shared/ui/SelectField";
import { TextField } from "../../shared/ui/TextField";
import { errorCodeOf } from "../../shared/api/apiErrors";
import { GYM_LANGUAGES } from "../platform/gymFormRules";
import { LogoSection } from "./LogoSection";
import { SelfRegistrationSection } from "./SelfRegistrationSection";

const MAX_NAME_LENGTH = 100;

interface Branding {
  readonly name: string;
  readonly language: GymLanguage;
}

function sameBranding(a: Branding, b: Branding): boolean {
  return a.name === b.name && a.language === b.language;
}

/** `/admin/settings`: the gym admin edits name and language and uploads the logo; the rest of the gym data is platform-managed and read-only. */
export function SettingsPage() {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const { data: me } = useGetMe();
  const [baseline, setBaseline] = useState<Branding | null>(null);
  const [values, setValues] = useState<Branding | null>(null);
  const [nameError, setNameError] = useState<string>();
  const mutation = useUpdateMyGym({
    mutation: {
      // Refreshing /me is what switches the interface language: the session gate follows `me.locale`.
      onSuccess: () => queryClient.invalidateQueries({ queryKey: getGetMeQueryKey() }),
    },
  });
  const errorCode = errorCodeOf(mutation.error);

  if (!me?.gym) return <p aria-busy="true">{t("common.loading")}</p>;
  const current: Branding = { name: me.gym.name, language: me.locale };
  // Same pattern as GymForm: an untouched form (or one whose edits the server now already reflects, e.g. after our own
  // save) adopts the server values; a dirty one keeps the edits and shows a notice, so another admin's change is never reverted silently.
  if (!baseline || !values) {
    setBaseline(current);
    setValues(current);
    return null;
  }
  const serverChanged = !sameBranding(current, baseline);
  if (serverChanged && (sameBranding(values, baseline) || sameBranding(values, current))) {
    setBaseline(current);
    setValues(current);
    return null;
  }
  const trimmed = values.name.trim();
  const unchanged = trimmed === baseline.name && values.language === baseline.language;

  function reload() {
    setBaseline(current);
    setValues(current);
    setNameError(undefined);
    mutation.reset();
  }

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    const invalid = trimmed === "" ? "nameRequired" : trimmed.length > MAX_NAME_LENGTH ? "nameTooLong" : null;
    setNameError(invalid ? t(`admin.settings.${invalid}`) : undefined);
    if (invalid || !baseline || !values) return;
    const patch: UpdateOwnGymRequest = {};
    if (trimmed !== baseline.name) patch.name = trimmed;
    if (values.language !== baseline.language) patch.language = values.language;
    if (Object.keys(patch).length > 0) mutation.mutate({ data: patch });
  }

  return (
    <section className="flex max-w-xl flex-col gap-gutter-lg">
      <h1 className="font-headline text-headline-lg text-light-primary">{t("admin.settings.title")}</h1>
      <form noValidate onSubmit={handleSubmit} aria-label={t("admin.settings.branding")} className="flex flex-col gap-gutter-md">
        {serverChanged && !unchanged ? (
          <div role="status" className="flex flex-wrap items-center gap-gutter-sm rounded-md bg-light-secondary-container p-gutter-sm text-body-md text-light-on-secondary-container">
            <span>{t("platform.gyms.form.staleNotice")}</span>
            <Button type="button" variant="secondary" onClick={reload}>{t("platform.gyms.form.reload")}</Button>
          </div>
        ) : null}
        <TextField label={t("admin.settings.name")} error={nameError} value={values.name} onChange={(event) => { setValues({ ...values, name: event.target.value }); mutation.reset(); }} />
        <SelectField label={t("admin.settings.language")} value={values.language} onChange={(event) => { setValues({ ...values, language: event.target.value as GymLanguage }); mutation.reset(); }}>
          {GYM_LANGUAGES.map((code) => <option key={code} value={code}>{t(`platform.gyms.form.languages.${code}`)}</option>)}
        </SelectField>
        {errorCode ? <p role="alert" className="text-body-md text-light-error">{t([`errors.${errorCode}`, "errors.UNKNOWN"])}</p> : null}
        <div role="status" className="text-body-md text-light-on-surface">{mutation.isSuccess && unchanged ? t("admin.settings.saved") : null}</div>
        <div>
          <Button type="submit" disabled={mutation.isPending || unchanged}>{t(mutation.isPending ? "admin.settings.saving" : "admin.settings.save")}</Button>
        </div>
      </form>
      <LogoSection name={me.gym.name} logoUrl={me.gym.logoUrl} />
      <SelfRegistrationSection />
      <section aria-labelledby="platform-fields" className="flex flex-col gap-gutter-sm">
        <h2 id="platform-fields" className="font-headline text-headline-md text-light-on-surface">{t("admin.settings.platformFields")}</h2>
        <dl className="flex flex-col gap-gutter-sm">
        <div className="flex flex-col gap-gutter-xs">
          <dt className="text-body-sm text-light-on-surface-variant">{t("admin.settings.code")}</dt>
          <dd className="font-mono text-mono-sm text-light-on-surface">{me.gym.code}</dd>
        </div>
        <div className="flex flex-col gap-gutter-xs">
          <dt className="text-body-sm text-light-on-surface-variant">{t("admin.settings.timezone")}</dt>
          <dd className="font-mono text-mono-sm text-light-on-surface">{me.gym.timezone}</dd>
        </div>
        </dl>
      </section>
    </section>
  );
}
