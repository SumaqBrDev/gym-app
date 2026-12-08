import { useEffect, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { getListPlatformExercisesQueryKey } from "../../../shared/api/generated/platform/platform";
import type { PlatformExercise } from "../../../shared/api/generated/model";
import { ExerciseCarousel } from "../../../shared/catalog/ExerciseCarousel";
import { ExerciseDescription } from "../../../shared/catalog/ExerciseDescription";
import { ExerciseMedia } from "../../../shared/catalog/ExerciseMedia";
import { ExerciseThumbnail } from "../../../shared/catalog/ExerciseThumbnail";
import { equipmentKey, muscleGroupKey } from "../../../shared/catalog/labels";
import { useSignedUrlRefreshOnError } from "../../../shared/media/useSignedUrlRefreshOnError";
import { Button } from "../../../shared/ui/Button";
import { EditPlatformExercise } from "./EditPlatformExercise";
import { PlatformExerciseGallery } from "./PlatformExerciseGallery";
import { RetirePlatformExerciseButton } from "./RetirePlatformExerciseButton";
import { EXERCISE_LANGUAGES, translationFor } from "./translationFor";

/** One row of the global catalog: summary and a toggle that opens the preview with every translation. */
export function PlatformExerciseItem({ exercise }: Readonly<{ exercise: PlatformExercise }>) {
  const { t, i18n } = useTranslation();
  const [open, setOpen] = useState(false);
  const [editing, setEditing] = useState(false);
  const [retiredWhileEditing, setRetiredWhileEditing] = useState(false);
  const toggleRef = useRef<HTMLButtonElement>(null);
  const headingRef = useRef<HTMLHeadingElement>(null);
  const media = useSignedUrlRefreshOnError(exercise.mediaUrl, getListPlatformExercisesQueryKey());
  const name = translationFor(exercise.translations, i18n.language).name;
  const images = exercise.images ?? [];
  const panelId = `preview-${exercise.id}`;

  useEffect(() => {
    if (editing) headingRef.current?.focus();
  }, [editing]);

  function closeEditor() {
    setEditing(false);
    toggleRef.current?.focus();
  }

  // A retired exercise cannot be edited (the API answers 404), so the form closes instead of offering a doomed save.
  if (open && editing && exercise.archived) {
    setEditing(false);
    setRetiredWhileEditing(true);
  }

  return (
    <li className="flex flex-col gap-gutter-sm py-gutter-sm">
      <div className="flex flex-wrap items-center justify-between gap-gutter-sm">
        <button ref={toggleRef} type="button" aria-expanded={open} aria-controls={panelId} onClick={() => { setOpen((value) => !value); setRetiredWhileEditing(false); }} className="flex min-h-12 items-center gap-gutter-sm text-left text-light-primary hover:underline">
          <ExerciseThumbnail images={images} mediaType={exercise.mediaType} mediaUrl={exercise.mediaUrl} />
          <span className="flex flex-col justify-center gap-gutter-xs">
            <span className="text-title-md font-title">{name}</span>
            <span className="text-body-sm text-light-on-surface-variant">{t(muscleGroupKey(exercise.muscleGroup))} · {t(equipmentKey(exercise.equipment))}</span>
          </span>
        </button>
        {exercise.archived ? <span className="rounded-md border border-light-outline-variant px-gutter-sm text-body-sm text-light-on-surface-variant">{t("platform.exercises.retired")}</span> : null}
      </div>
      {retiredWhileEditing && !editing ? <p role="status" className="text-body-md text-light-on-surface-variant">{t("platform.exercises.retiredNotice")}</p> : null}
      {open && editing ? (
        <div id={panelId} className="flex flex-col gap-gutter-md">
          <h2 ref={headingRef} tabIndex={-1} className="text-title-md font-title text-light-on-surface">{t("platform.exercises.form.editTitle", { name })}</h2>
          <EditPlatformExercise exercise={exercise} onDone={closeEditor} />
        </div>
      ) : open ? (
        <div id={panelId} className="flex flex-col gap-gutter-md">
          <dl className="grid gap-gutter-md md:grid-cols-3">
            {EXERCISE_LANGUAGES.map((language) => (
              <div key={language} lang={language} className="flex flex-col gap-gutter-xs">
                <dt className="text-body-sm font-label text-light-on-surface-variant">{t(`platform.exercises.language.${language}`)}</dt>
                <dd className="text-body-md text-light-on-surface">
                  <span className="font-title">{exercise.translations[language].name}</span>
                  <ExerciseDescription text={exercise.translations[language].description} />
                </dd>
              </div>
            ))}
          </dl>
          {exercise.archived ? null : (
            <div className="flex flex-wrap gap-gutter-sm">
              <Button type="button" onClick={() => { setRetiredWhileEditing(false); setEditing(true); }}>{t("platform.exercises.edit")}</Button>
              <RetirePlatformExerciseButton exercise={exercise} />
            </div>
          )}
          <ExerciseCarousel key={exercise.id} name={name} images={images} queryKey={getListPlatformExercisesQueryKey()} />
          {exercise.archived ? null : <PlatformExerciseGallery exercise={exercise} />}
          {images.length === 0 || exercise.mediaUrl ? <ExerciseMedia name={name} mediaType={exercise.mediaType} mediaUrl={exercise.mediaUrl} onError={media.onError} onLoad={media.onLoad} /> : null}
        </div>
      ) : null}
    </li>
  );
}
