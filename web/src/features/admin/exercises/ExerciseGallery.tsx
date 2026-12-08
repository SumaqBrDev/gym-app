import { useQueryClient } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { getGetExerciseQueryKey, useReplaceExerciseImages } from "../../../shared/api/generated/catalog/catalog";
import type { Exercise } from "../../../shared/api/generated/model";
import { ExerciseGalleryEditor } from "../../../shared/catalog/ExerciseGalleryEditor";
import { invalidateExercises } from "./invalidateExercises";

/** Gallery editor of a custom exercise of the gym: saves through `PUT /exercises/{id}/images` and refreshes every exercise query. */
export function ExerciseGallery({ exercise }: Readonly<{ exercise: Exercise }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const mutation = useReplaceExerciseImages({
    mutation: {
      onSuccess: async (updated) => {
        queryClient.setQueryData(getGetExerciseQueryKey(exercise.id), updated);
        await invalidateExercises(queryClient);
      },
    },
  });
  const images = exercise.images ?? [];
  const code = errorCodeOf(mutation.error);
  return (
    <ExerciseGalleryEditor
      key={images.map((image) => image.mediaId).join()}
      images={images}
      pending={mutation.isPending}
      errorMessage={code ? t([`errors.${code}`, "errors.UNKNOWN"]) : null}
      onEdit={mutation.reset}
      onSave={(mediaIds) => mutation.mutate({ id: exercise.id, data: { mediaIds } })}
    />
  );
}
