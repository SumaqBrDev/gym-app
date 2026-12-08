import { useEffect, useId, useState, type SubmitEvent } from "react";
import { useTranslation } from "react-i18next";
import type { Exercise } from "../../../shared/api/generated/model";
import { EQUIPMENT, equipmentKey, MUSCLE_GROUPS, muscleGroupKey } from "../../../shared/catalog/labels";
import { MediaPicker } from "../../../shared/media/MediaPicker";
import { Button } from "../../../shared/ui/Button";
import { SelectField } from "../../../shared/ui/SelectField";
import { TextField } from "../../../shared/ui/TextField";
import type { ExerciseValues } from "./exerciseRequests";

const MAX_NAME_LENGTH = 100;
const MAX_DESCRIPTION_LENGTH = 2000;

interface ExerciseFormProps {
  /** The exercise being edited; absent when creating. */
  readonly initial?: Exercise;
  readonly submitLabel: string;
  readonly pending: boolean;
  /** Translated failure of the last attempt, shown as an alert. */
  readonly error?: string | null;
  readonly onSubmit: (values: ExerciseValues) => void;
  readonly onCancel?: () => void;
  /** Tells the owner whether the fields differ from `initial` (an upload or media removal counts), so it can protect unsaved edits. */
  readonly onDirtyChange?: (dirty: boolean) => void;
}

/** Fields of a custom exercise (create or edit): name, description, muscle group, equipment and an optional media upload. */
export function ExerciseForm({ initial, submitLabel, pending, error, onSubmit, onCancel, onDirtyChange }: Readonly<ExerciseFormProps>) {
  const { t } = useTranslation();
  const descriptionId = useId();
  const [name, setName] = useState(initial?.name ?? "");
  const [description, setDescription] = useState(initial?.description ?? "");
  const [muscleGroup, setMuscleGroup] = useState(initial?.muscleGroup ?? MUSCLE_GROUPS[0]!);
  const [equipment, setEquipment] = useState(initial?.equipment ?? EQUIPMENT[0]!);
  const [mediaId, setMediaId] = useState<string | null>(null);
  const [clearMedia, setClearMedia] = useState(false);
  const [nameError, setNameError] = useState(false);
  const [descriptionError, setDescriptionError] = useState(false);
  const [uploading, setUploading] = useState(false);
  const descriptionErrorId = useId();
  const dirty = initial !== undefined && (
    name !== initial.name || description !== (initial.description ?? "") || muscleGroup !== initial.muscleGroup
    || equipment !== initial.equipment || mediaId !== null || clearMedia
  );

  useEffect(() => {
    onDirtyChange?.(dirty);
  }, [dirty, onDirtyChange]);

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    // Saving mid-upload would silently drop the media, whichever way the submit was triggered (button or Enter).
    if (uploading) return;
    // The API cannot clear a description, so an emptied one is refused here instead of being dropped silently.
    const descriptionRemoved = initial !== undefined && description.trim() === "" && (initial.description ?? "").trim() !== "";
    setNameError(name.trim() === "");
    setDescriptionError(descriptionRemoved);
    if (name.trim() === "" || descriptionRemoved) return;
    onSubmit({ name, description, muscleGroup, equipment, mediaId, clearMedia });
  }

  return (
    <form noValidate onSubmit={handleSubmit} className="flex max-w-xl flex-col gap-gutter-md">
      <TextField label={t("admin.exercises.form.name")} value={name} maxLength={MAX_NAME_LENGTH} error={nameError && name.trim() === "" ? t("admin.exercises.form.nameRequired") : undefined} onChange={(event) => setName(event.target.value)} />
      <div className="flex flex-col gap-gutter-xs">
        <label htmlFor={descriptionId} className="text-body-sm font-label text-light-on-surface">{t("admin.exercises.description")}</label>
        <textarea id={descriptionId} value={description} maxLength={MAX_DESCRIPTION_LENGTH} rows={4} aria-invalid={descriptionError ? true : undefined} aria-describedby={descriptionError ? descriptionErrorId : undefined} onChange={(event) => { setDescription(event.target.value); setDescriptionError(false); }} className="rounded-md border border-light-outline bg-light-surface-container-lowest p-gutter-sm text-body-md text-light-on-surface focus:outline-2 focus:outline-light-primary" />
        <p className="text-body-sm text-light-on-surface-variant">{t("catalog.description.counter", { length: description.length, max: MAX_DESCRIPTION_LENGTH })}</p>
        {descriptionError ? <p id={descriptionErrorId} role="alert" className="text-body-sm text-light-error">{t("admin.exercises.form.descriptionRequired")}</p> : null}
      </div>
      <SelectField label={t("admin.exercises.muscleGroup")} value={muscleGroup} onChange={(event) => setMuscleGroup(event.target.value as typeof muscleGroup)}>
        {MUSCLE_GROUPS.map((value) => <option key={value} value={value}>{t(muscleGroupKey(value))}</option>)}
      </SelectField>
      <SelectField label={t("admin.exercises.equipment")} value={equipment} onChange={(event) => setEquipment(event.target.value as typeof equipment)}>
        {EQUIPMENT.map((value) => <option key={value} value={value}>{t(equipmentKey(value))}</option>)}
      </SelectField>
      <MediaPicker
        label={t("admin.exercises.form.media")}
        hint={t("admin.exercises.form.mediaHint")}
        purpose="EXERCISE_MEDIA"
        disabled={pending}
        onStart={() => setMediaId(null)}
        onUploadingChange={setUploading}
        onUploaded={(id) => {
          setMediaId(id);
          setClearMedia(false);
        }}
      />
      <div role="status" className="text-body-sm text-light-on-surface">
        {uploading ? t("admin.exercises.form.uploadInProgress") : mediaId ? t("admin.exercises.form.mediaReady") : null}
      </div>
      {initial?.mediaUrl ? (
        <label className="flex min-h-12 items-center gap-gutter-sm text-body-md text-light-on-surface">
          <input type="checkbox" checked={clearMedia && !mediaId} disabled={mediaId !== null || pending} onChange={(event) => setClearMedia(event.target.checked)} />
          {t("admin.exercises.form.clearMedia")}
        </label>
      ) : null}
      {error ? <p role="alert" className="text-body-md text-light-error">{error}</p> : null}
      <div className="flex flex-wrap gap-gutter-sm">
        <Button type="submit" disabled={pending || uploading}>{submitLabel}</Button>
        {onCancel ? <Button type="button" variant="secondary" disabled={pending} onClick={onCancel}>{t("common.cancel")}</Button> : null}
      </div>
    </form>
  );
}
