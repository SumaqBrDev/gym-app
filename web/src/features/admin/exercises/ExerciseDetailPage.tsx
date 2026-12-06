import { useTranslation } from "react-i18next";
import { Link, useParams } from "react-router";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { getGetExerciseQueryKey, useGetExercise } from "../../../shared/api/generated/catalog/catalog";
import { ExerciseMedia } from "../../../shared/catalog/ExerciseMedia";
import { equipmentKey, muscleGroupKey } from "../../../shared/catalog/labels";
import { useSignedUrlRefreshOnError } from "../../../shared/media/useSignedUrlRefreshOnError";

/** `/admin/exercises/:id`: one exercise with its media; global exercises are read-only. */
export function ExerciseDetailPage() {
  const { t } = useTranslation();
  const { id = "" } = useParams();
  const { data: exercise, error } = useGetExercise(id);
  const refreshMedia = useSignedUrlRefreshOnError(exercise?.mediaUrl, getGetExerciseQueryKey(id));
  const code = errorCodeOf(error);
  const back = <Link to="/admin/exercises" className="inline-flex min-h-12 items-center text-body-md text-light-primary hover:underline">{t("admin.exercises.back")}</Link>;

  if (!exercise) {
    return (
      <section className="flex flex-col items-start gap-gutter-md">
        {code ? <p role="alert" className="text-body-md text-light-error">{t([`errors.${code}`, "errors.UNKNOWN"])}</p> : <p aria-busy="true">{t("common.loading")}</p>}
        {back}
      </section>
    );
  }
  const global = exercise.scope === "GLOBAL";
  return (
    <section className="flex flex-col gap-gutter-lg">
      {back}
      <div className="flex flex-wrap items-center gap-gutter-sm">
        <h1 className="font-headline text-headline-lg text-light-primary">{exercise.name}</h1>
        <span className="rounded-md border border-light-outline-variant px-gutter-sm text-body-sm text-light-on-surface-variant">{t(global ? "admin.exercises.global" : "admin.exercises.custom")}</span>
      </div>
      {global ? <p className="text-body-md text-light-on-surface-variant">{t("admin.exercises.readOnly")}</p> : null}
      <dl className="grid gap-gutter-md md:grid-cols-2">
        <div className="flex flex-col gap-gutter-xs">
          <dt className="text-body-sm text-light-on-surface-variant">{t("admin.exercises.muscleGroup")}</dt>
          <dd className="text-body-md text-light-on-surface">{t(muscleGroupKey(exercise.muscleGroup))}</dd>
        </div>
        <div className="flex flex-col gap-gutter-xs">
          <dt className="text-body-sm text-light-on-surface-variant">{t("admin.exercises.equipment")}</dt>
          <dd className="text-body-md text-light-on-surface">{t(equipmentKey(exercise.equipment))}</dd>
        </div>
        <div className="flex flex-col gap-gutter-xs md:col-span-2">
          <dt className="text-body-sm text-light-on-surface-variant">{t("admin.exercises.description")}</dt>
          <dd className="whitespace-pre-line text-body-md text-light-on-surface">{exercise.description || t("admin.exercises.noDescription")}</dd>
        </div>
      </dl>
      <ExerciseMedia name={exercise.name} mediaType={exercise.mediaType} mediaUrl={exercise.mediaUrl} onError={refreshMedia} />
    </section>
  );
}
