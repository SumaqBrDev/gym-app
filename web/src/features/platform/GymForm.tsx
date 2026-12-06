import { useState, type SubmitEvent } from "react";
import { useTranslation } from "react-i18next";
import { Button } from "../../shared/ui/Button";
import { SelectField } from "../../shared/ui/SelectField";
import { TextField } from "../../shared/ui/TextField";
import {
  GYM_LANGUAGES,
  listTimeZones,
  normalizeGymCode,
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
  readonly onSubmit: (values: GymFormValues) => void;
}

/** Create/edit gym form. In edit mode the code is read-only and saving stays disabled until something changes. */
export function GymForm({ mode, initial, submitting, formError, codeError, onSubmit }: GymFormProps) {
  const { t } = useTranslation();
  const [values, setValues] = useState<GymFormValues>(initial);
  const [errors, setErrors] = useState<GymFormErrors>({});
  const isEdit = mode === "edit";
  const timeZones = listTimeZones(initial.timezone);
  const unchanged = (Object.keys(initial) as (keyof GymFormValues)[]).every((key) => values[key] === initial[key]);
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
    onSubmit({ ...values, code: normalizeGymCode(values.code), name: values.name.trim() });
  }

  return (
    <form onSubmit={handleSubmit} className="flex max-w-xl flex-col gap-gutter-md" noValidate>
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
