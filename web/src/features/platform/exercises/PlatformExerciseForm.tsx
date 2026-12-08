import { useEffect, useId, useState, type SubmitEvent } from "react";
import { useTranslation } from "react-i18next";
import type { Equipment, ExerciseTranslation, ExerciseTranslations, MuscleGroup, PlatformExercise } from "../../../shared/api/generated/model";
import { EQUIPMENT, equipmentKey, MUSCLE_GROUPS, muscleGroupKey } from "../../../shared/catalog/labels";
import { MediaPicker } from "../../../shared/media/MediaPicker";
import { Button } from "../../../shared/ui/Button";
import { SelectField } from "../../../shared/ui/SelectField";
import { TextField } from "../../../shared/ui/TextField";
import type { PlatformExerciseValues } from "./platformExerciseRequests";
import { EXERCISE_LANGUAGES, type ExerciseLanguage } from "./translationFor";

const MAX_NAME_LENGTH = 100;
const MAX_DESCRIPTION_LENGTH = 2000;
const EMPTY: ExerciseTranslation = { name: "", description: "" };

interface PlatformExerciseFormProps {
  /** The exercise being edited; absent when creating. */
  readonly initial?: PlatformExercise;
  readonly submitLabel: string;
  readonly pending: boolean;
  /** Translated failure of the last attempt, shown as an alert. */
  readonly error?: string | null;
  readonly onSubmit: (values: PlatformExerciseValues) => void;
  readonly onCancel?: () => void;
  /** Tells the owner whether the fields differ from `initial` (an upload counts), so it can protect unsaved edits. */
  readonly onDirtyChange?: (dirty: boolean) => void;
  /** Explains why the current values cannot be saved (e.g. a clash with a change made elsewhere); while it returns text, Save is disabled and the text is shown. */
  readonly blockedReason?: (values: PlatformExerciseValues) => string | null;
}

const isFilled = (value: string) => value.trim() !== "";

/** Fields of a global exercise: name and description in es, en and pt-BR (all required), muscle group, equipment and an optional media upload. */
export function PlatformExerciseForm({ initial, submitLabel, pending, error, onSubmit, onCancel, onDirtyChange, blockedReason }: Readonly<PlatformExerciseFormProps>) {
  const { t } = useTranslation();
  const idBase = useId();
  const [translations, setTranslations] = useState<ExerciseTranslations>(initial?.translations ?? { es: EMPTY, en: EMPTY, "pt-BR": EMPTY });
  const [muscleGroup, setMuscleGroup] = useState<MuscleGroup>(initial?.muscleGroup ?? MUSCLE_GROUPS[0]!);
  const [equipment, setEquipment] = useState<Equipment>(initial?.equipment ?? EQUIPMENT[0]!);
  const [mediaId, setMediaId] = useState<string | null>(null);
  const [submitted, setSubmitted] = useState(false);
  const [uploading, setUploading] = useState(false);
  const dirty = initial !== undefined && (
    muscleGroup !== initial.muscleGroup || equipment !== initial.equipment || mediaId !== null
    || EXERCISE_LANGUAGES.some((language) => translations[language].name !== initial.translations[language].name || translations[language].description !== initial.translations[language].description)
  );

  const blocked = blockedReason?.({ translations, muscleGroup, equipment, mediaId }) ?? null;

  useEffect(() => {
    onDirtyChange?.(dirty);
  }, [dirty, onDirtyChange]);

  function setField(language: ExerciseLanguage, field: keyof ExerciseTranslation, value: string) {
    setTranslations((current) => ({ ...current, [language]: { ...current[language], [field]: value } }));
  }

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    // Saving mid-upload would silently drop the media, whichever way the submit was triggered (button or Enter).
    if (uploading || blocked) return;
    setSubmitted(true);
    if (EXERCISE_LANGUAGES.some((language) => !isFilled(translations[language].name) || !isFilled(translations[language].description))) return;
    onSubmit({ translations, muscleGroup, equipment, mediaId });
  }

  return (
    <form noValidate onSubmit={handleSubmit} className="flex max-w-xl flex-col gap-gutter-md">
      {EXERCISE_LANGUAGES.map((language) => {
        const descriptionId = `${idBase}-${language}-description`;
        const descriptionError = submitted && !isFilled(translations[language].description);
        return (
          <fieldset key={language} lang={language} className="flex flex-col gap-gutter-sm rounded-md border border-light-outline-variant p-gutter-md">
            <legend className="px-gutter-xs text-body-md font-label text-light-on-surface">{t(`platform.exercises.language.${language}`)}</legend>
            <TextField label={t("platform.exercises.form.name")} value={translations[language].name} maxLength={MAX_NAME_LENGTH} error={submitted && !isFilled(translations[language].name) ? t("platform.exercises.form.nameRequired") : undefined} onChange={(event) => setField(language, "name", event.target.value)} />
            <div className="flex flex-col gap-gutter-xs">
              <label htmlFor={descriptionId} className="text-body-sm font-label text-light-on-surface">{t("platform.exercises.form.description")}</label>
              <textarea id={descriptionId} value={translations[language].description} maxLength={MAX_DESCRIPTION_LENGTH} rows={3} aria-invalid={descriptionError ? true : undefined} aria-describedby={descriptionError ? `${descriptionId}-error` : undefined} onChange={(event) => setField(language, "description", event.target.value)} className="rounded-md border border-light-outline bg-light-surface-container-lowest p-gutter-sm text-body-md text-light-on-surface focus:outline-2 focus:outline-light-primary" />
              <p className="text-body-sm text-light-on-surface-variant">{t("catalog.description.counter", { length: translations[language].description.length, max: MAX_DESCRIPTION_LENGTH })}</p>
              {descriptionError ? <p id={`${descriptionId}-error`} role="alert" className="text-body-sm text-light-error">{t("platform.exercises.form.descriptionRequired")}</p> : null}
            </div>
          </fieldset>
        );
      })}
      <SelectField label={t("platform.exercises.form.muscleGroup")} value={muscleGroup} onChange={(event) => setMuscleGroup(event.target.value as MuscleGroup)}>
        {MUSCLE_GROUPS.map((value) => <option key={value} value={value}>{t(muscleGroupKey(value))}</option>)}
      </SelectField>
      <SelectField label={t("platform.exercises.form.equipment")} value={equipment} onChange={(event) => setEquipment(event.target.value as Equipment)}>
        {EQUIPMENT.map((value) => <option key={value} value={value}>{t(equipmentKey(value))}</option>)}
      </SelectField>
      <MediaPicker
        label={t("platform.exercises.form.media")}
        hint={t(initial?.mediaUrl ? "platform.exercises.form.mediaReplaceHint" : "platform.exercises.form.mediaHint")}
        purpose="EXERCISE_MEDIA"
        disabled={pending}
        onStart={() => setMediaId(null)}
        onUploadingChange={setUploading}
        onUploaded={setMediaId}
      />
      <div role="status" className="text-body-sm text-light-on-surface">
        {uploading ? t("platform.exercises.form.uploadInProgress") : mediaId ? t("platform.exercises.form.mediaReady") : null}
      </div>
      {blocked ? <p role="status" className="text-body-md text-light-on-surface">{blocked}</p> : null}
      {error ? <p role="alert" className="text-body-md text-light-error">{error}</p> : null}
      <div className="flex flex-wrap gap-gutter-sm">
        <Button type="submit" disabled={pending || uploading || blocked !== null}>{submitLabel}</Button>
        {onCancel ? <Button type="button" variant="secondary" disabled={pending} onClick={onCancel}>{t("common.cancel")}</Button> : null}
      </div>
    </form>
  );
}
