import { useQueryClient } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { getGetExerciseQueryKey, useUpdateExercise } from "../../../shared/api/generated/catalog/catalog";
import type { Exercise } from "../../../shared/api/generated/model";
import { ExerciseForm } from "./ExerciseForm";
import { toUpdateRequest } from "./exerciseRequests";
import { invalidateExercises } from "./invalidateExercises";

/** Edit form of a custom exercise: sends only the changed fields, and closes without a request when nothing changed. */
export function EditExercise({ exercise, onDone }: Readonly<{ exercise: Exercise; onDone: () => void }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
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

  return (
    <ExerciseForm
      initial={exercise}
      submitLabel={t("admin.exercises.form.save")}
      pending={mutation.isPending}
      error={code ? t([`errors.${code}`, "errors.UNKNOWN"]) : null}
      onCancel={onDone}
      onSubmit={(values) => {
        const data = toUpdateRequest(exercise, values);
        if (Object.keys(data).length === 0) onDone();
        else mutation.mutate({ id: exercise.id, data });
      }}
    />
  );
}
