import { useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { useTranslation } from "react-i18next";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { useUpdatePlatformExercise } from "../../../shared/api/generated/platform/platform";
import type { PlatformExercise } from "../../../shared/api/generated/model";
import { Button } from "../../../shared/ui/Button";
import { invalidatePlatformExercises } from "./invalidatePlatformExercises";
import { PlatformExerciseForm } from "./PlatformExerciseForm";
import { hasTranslationConflict, toUpdatePlatformRequest } from "./platformExerciseRequests";
import { EXERCISE_LANGUAGES } from "./translationFor";

/** The media URL minus its query: the signature changes on every refetch but the path identifies the file (the contract exposes no media id). */
const mediaIdentity = (exercise: PlatformExercise) => exercise.mediaUrl?.split("?")[0] ?? null;

/** The fields the form edits; the media is compared by its URL path, never by its signature. */
function sameEditableFields(a: PlatformExercise, b: PlatformExercise): boolean {
  return a.muscleGroup === b.muscleGroup && a.equipment === b.equipment && (a.mediaType ?? null) === (b.mediaType ?? null) && mediaIdentity(a) === mediaIdentity(b)
    && EXERCISE_LANGUAGES.every((language) => a.translations[language].name === b.translations[language].name && a.translations[language].description === b.translations[language].description);
}

/**
 * Edit form of a global exercise: sends only the fields changed against the exercise the form was opened with, and closes
 * without a request when nothing changed. If the server copy changes meanwhile, an untouched form adopts it and a dirty one
 * keeps the edits and offers a reload. On save, the languages it did not edit come from the fresh server copy; if it edited a
 * language that also changed elsewhere, Save stays disabled until the reload, so another superadmin's change is never reverted silently.
 */
export function EditPlatformExercise({ exercise, onDone }: Readonly<{ exercise: PlatformExercise; onDone: () => void }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const [snapshot, setSnapshot] = useState(exercise);
  const [formKey, setFormKey] = useState(0);
  const [dirty, setDirty] = useState(false);
  const mutation = useUpdatePlatformExercise({
    mutation: {
      onSuccess: async () => {
        await invalidatePlatformExercises(queryClient);
        onDone();
      },
    },
  });
  const code = errorCodeOf(mutation.error);
  const serverChanged = !sameEditableFields(exercise, snapshot);

  function adoptServerCopy() {
    setSnapshot(exercise);
    setDirty(false);
    setFormKey((key) => key + 1);
  }

  if (serverChanged && !dirty) {
    adoptServerCopy();
    return null;
  }

  return (
    <>
      {serverChanged ? (
        <div role="status" className="flex max-w-xl flex-wrap items-center gap-gutter-sm rounded-md bg-light-secondary-container p-gutter-sm text-body-md text-light-on-secondary-container">
          <span>{t("platform.exercises.form.staleNotice")}</span>
          <Button type="button" variant="secondary" onClick={() => { adoptServerCopy(); mutation.reset(); }}>{t("platform.exercises.form.reload")}</Button>
        </div>
      ) : null}
      <PlatformExerciseForm
        key={formKey}
        initial={snapshot}
        submitLabel={t("platform.exercises.form.save")}
        pending={mutation.isPending}
        error={code ? t([`errors.${code}`, "errors.UNKNOWN"]) : null}
        onCancel={onDone}
        onDirtyChange={setDirty}
        blockedReason={(values) => (serverChanged && hasTranslationConflict(snapshot, exercise, values) ? t("platform.exercises.form.conflictNotice") : null)}
        onSubmit={(values) => {
          const data = toUpdatePlatformRequest(snapshot, values, exercise);
          if (Object.keys(data).length === 0) onDone();
          else mutation.mutate({ id: exercise.id, data });
        }}
      />
    </>
  );
}
