import { useQueryClient } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { useReplacePlatformExerciseImages } from "../../../shared/api/generated/platform/platform";
import type { PlatformExercise } from "../../../shared/api/generated/model";
import { ExerciseGalleryEditor } from "../../../shared/catalog/ExerciseGalleryEditor";
import { invalidatePlatformExercises } from "./invalidatePlatformExercises";

/** Gallery editor of a global exercise: saves through `PUT /platform/exercises/{id}/images` and refreshes the catalog. */
export function PlatformExerciseGallery({ exercise }: Readonly<{ exercise: PlatformExercise }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const mutation = useReplacePlatformExerciseImages({ mutation: { onSuccess: () => invalidatePlatformExercises(queryClient) } });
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
