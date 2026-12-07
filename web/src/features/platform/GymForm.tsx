import { useState, type SubmitEvent } from "react";
import { useTranslation } from "react-i18next";
import { Button } from "../../shared/ui/Button";
import { SelectField } from "../../shared/ui/SelectField";
import { TextField } from "../../shared/ui/TextField";
import {
  GYM_LANGUAGES,
  listTimeZones,
  normalizeGymCode,
  sameGymValues,
  validateGymForm,
  type GymFormErrors,
  type GymFormValues,
} from "./gymFormRules";

interface GymFormProps {
  readonly mode: "create" | "edit";
  readonly initial: GymFormValues;
  readonly submitting: boolean;
  /** Translated error that is not tied to one field. */
  readonly formError: string | null;
  /** Translated error returned by the backend for the code field (code already taken). */
  readonly codeError?: string;
  /** Receives the values plus the baseline they were edited from, so callers can diff against what the user actually saw. */
  readonly onSubmit: (values: GymFormValues, baseline: GymFormValues) => void;
}

/**
 * Create/edit gym form. In edit mode the code is read-only and saving stays disabled until something changes.
 * `initial` may change while the form is open (a refetch): an untouched form adopts it silently, a dirty one
 * keeps the user's edits and shows a notice with a reload action.
 */
export function GymForm({ mode, initial, submitting, formError, codeError, onSubmit }: GymFormProps) {
  const { t } = useTranslation();
  const [baseline, setBaseline] = useState<GymFormValues>(initial);
  const [values, setValues] = useState<GymFormValues>(initial);
  const [errors, setErrors] = useState<GymFormErrors>({});
  const isEdit = mode === "edit";
  const timeZones = listTimeZones(values.timezone || initial.timezone);
  const unchanged = sameGymValues(values, baseline);
  const serverChanged = !sameGymValues(initial, baseline);

  if (serverChanged && unchanged) {
    setBaseline(initial);
    setValues(initial);
  }

  function reload() {
    setBaseline(initial);
    setValues(initial);
    setErrors({});
  }
  const message = (key: keyof GymFormValues) => {
    const errorKey = errors[key];
    return errorKey ? t(`platform.gyms.form.errors.${errorKey}`) : undefined;
  };
  const set = <K extends keyof GymFormValues>(key: K, value: GymFormValues[K]) => setValues((current) => ({ ...current, [key]: value }));

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    const found = validateGymForm(values, { includeCode: !isEdit });
    setErrors(found);
    if (Object.keys(found).length > 0) return;
    onSubmit({ ...values, code: normalizeGymCode(values.code), name: values.name.trim() }, baseline);
  }

  return (
    <form onSubmit={handleSubmit} className="flex max-w-xl flex-col gap-gutter-md" noValidate>
      {serverChanged && !unchanged ? (
        <div role="status" className="flex flex-wrap items-center gap-gutter-sm rounded-md bg-light-secondary-container p-gutter-sm text-body-md text-light-on-secondary-container">
          <span>{t("platform.gyms.form.staleNotice")}</span>
          <Button type="button" variant="secondary" onClick={reload}>
            {t("platform.gyms.form.reload")}
          </Button>
        </div>
      ) : null}
      <TextField
        label={t("platform.gyms.form.code")}
        hint={t(isEdit ? "platform.gyms.form.codeHintEdit" : "platform.gyms.form.codeHint")}
        error={message("code") ?? codeError}
        value={values.code}
        onChange={(event) => set("code", event.target.value)}
        readOnly={isEdit}
        autoCapitalize="none"
        autoCorrect="off"
        spellCheck={false}
        className={isEdit ? "bg-light-surface-container-low font-mono" : "font-mono"}
        required
      />
      <TextField
        label={t("platform.gyms.form.name")}
        error={message("name")}
        value={values.name}
        onChange={(event) => set("name", event.target.value)}
        maxLength={100}
        required
      />
      <div className="grid gap-gutter-md md:grid-cols-2">
        <SelectField label={t("platform.gyms.form.language")} value={values.language} onChange={(event) => set("language", event.target.value as GymFormValues["language"])}>
          {GYM_LANGUAGES.map((language) => (
            <option key={language} value={language}>
              {t(`platform.gyms.form.languages.${language}`)}
            </option>
          ))}
        </SelectField>
        <SelectField label={t("platform.gyms.form.timezone")} error={message("timezone")} value={values.timezone} onChange={(event) => set("timezone", event.target.value)} required>
          <option value="" disabled>
            {t("platform.gyms.form.timezonePlaceholder")}
          </option>
          {timeZones.map((zone) => (
            <option key={zone} value={zone}>
              {zone}
            </option>
          ))}
        </SelectField>
      </div>
      <TextField
        label={t("platform.gyms.form.validUntil")}
        error={message("validUntil")}
        type="date"
        value={values.validUntil}
        onChange={(event) => set("validUntil", event.target.value)}
        required
      />
      {formError ? (
        <p role="alert" className="text-body-md text-light-error">
          {formError}
        </p>
      ) : null}
      <Button type="submit" disabled={submitting || (isEdit && unchanged)}>
        {submitting ? t("platform.gyms.form.saving") : t(isEdit ? "platform.gyms.form.save" : "platform.gyms.form.create")}
      </Button>
    </form>
  );
}
