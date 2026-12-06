import { useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { useTranslation } from "react-i18next";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { getGetExerciseQueryKey, useUpdateExercise } from "../../../shared/api/generated/catalog/catalog";
import type { Exercise } from "../../../shared/api/generated/model";
import { Button } from "../../../shared/ui/Button";
import { ExerciseForm } from "./ExerciseForm";
import { toUpdateRequest } from "./exerciseRequests";
import { invalidateExercises } from "./invalidateExercises";

/** The fields the form edits; the signed media URL is left out because it changes on every refetch. */
function sameEditableFields(a: Exercise, b: Exercise): boolean {
  return a.name === b.name && (a.description ?? "") === (b.description ?? "") && a.muscleGroup === b.muscleGroup
    && a.equipment === b.equipment && (a.mediaType ?? null) === (b.mediaType ?? null);
}

/**
 * Edit form of a custom exercise: sends only the fields changed against the exercise the form was opened with, and closes
 * without a request when nothing changed. If the server copy changes meanwhile, an untouched form adopts it and a dirty one
 * keeps the edits and offers a reload, so another admin's change is never reverted silently.
 */
export function EditExercise({ exercise, onDone }: Readonly<{ exercise: Exercise; onDone: () => void }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const [snapshot, setSnapshot] = useState(exercise);
  const [formKey, setFormKey] = useState(0);
  const [dirty, setDirty] = useState(false);
  const mutation = useUpdateExercise({
    mutation: {
      onSuccess: async (updated) => {
        queryClient.setQueryData(getGetExerciseQueryKey(exercise.id), updated);
        await invalidateExercises(queryClient);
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
          <span>{t("admin.exercises.form.staleNotice")}</span>
          <Button type="button" variant="secondary" onClick={() => { adoptServerCopy(); mutation.reset(); }}>{t("admin.exercises.form.reload")}</Button>
        </div>
      ) : null}
      <ExerciseForm
        key={formKey}
        initial={snapshot}
        submitLabel={t("admin.exercises.form.save")}
        pending={mutation.isPending}
        error={code ? t([`errors.${code}`, "errors.UNKNOWN"]) : null}
        onCancel={onDone}
        onDirtyChange={setDirty}
        onSubmit={(values) => {
          const data = toUpdateRequest(snapshot, values);
          if (Object.keys(data).length === 0) onDone();
          else mutation.mutate({ id: exercise.id, data });
        }}
      />
    </>
  );
}
