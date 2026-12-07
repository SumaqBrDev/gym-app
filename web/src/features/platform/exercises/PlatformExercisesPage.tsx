import { keepPreviousData } from "@tanstack/react-query";
import { useState } from "react";
import { useTranslation } from "react-i18next";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { useListPlatformExercises } from "../../../shared/api/generated/platform/platform";
import { Button } from "../../../shared/ui/Button";
import { LinkButton } from "../../../shared/ui/LinkButton";
import { PlatformExerciseItem } from "./PlatformExerciseItem";

const PAGE_SIZE = 20;

/** `/platform/exercises`: the global catalog with its retired exercises, paged. The contract offers no filters or search. */
export function PlatformExercisesPage() {
  const { t } = useTranslation();
  const [offset, setOffset] = useState(0);
  const { data, error, refetch } = useListPlatformExercises({ limit: PAGE_SIZE, offset }, { query: { placeholderData: keepPreviousData } });
  const code = errorCodeOf(error);

  let body;
  if (data) {
    const empty = data.items.length === 0;
    body = (
      <>
        {empty ? (
          <p className="text-body-md text-light-on-surface-variant">{t("platform.exercises.empty")}</p>
        ) : (
          <ul aria-label={t("platform.exercises.title")} className="divide-y divide-light-outline-variant border-y border-light-outline-variant">
            {data.items.map((exercise) => <PlatformExerciseItem key={exercise.id} exercise={exercise} />)}
          </ul>
        )}
        {/* A page past the end (the catalog shrank meanwhile) is empty but still needs a way back. */}
        {empty && data.offset === 0 ? null : (
        <div className="flex flex-wrap items-center justify-between gap-gutter-sm">
          <p role="status" className="text-body-sm text-light-on-surface-variant">
            {empty ? null : t("platform.exercises.range", { from: data.offset + 1, to: data.offset + data.items.length, total: data.total })}
          </p>
          <div className="flex gap-gutter-sm">
            <Button type="button" variant="secondary" disabled={data.offset === 0} onClick={() => setOffset(Math.max(0, data.offset - PAGE_SIZE))}>{t("platform.exercises.previous")}</Button>
            <Button type="button" variant="secondary" disabled={data.offset + data.items.length >= data.total} onClick={() => setOffset(data.offset + PAGE_SIZE)}>{t("platform.exercises.next")}</Button>
          </div>
        </div>
        )}
      </>
    );
  } else if (code) {
    body = (
      <div className="flex flex-col items-start gap-gutter-sm">
        <p role="alert" className="text-body-md text-light-error">{t([`errors.${code}`, "errors.UNKNOWN"])}</p>
        <Button type="button" onClick={() => void refetch()}>{t("common.retry")}</Button>
      </div>
    );
  } else {
    body = <p aria-busy="true">{t("common.loading")}</p>;
  }

  return (
    <section className="flex flex-col gap-gutter-lg">
      <div className="flex flex-wrap items-center justify-between gap-gutter-md">
        <h1 className="font-headline text-headline-lg text-light-primary">{t("platform.exercises.title")}</h1>
        <LinkButton to="/platform/exercises/new">{t("platform.exercises.new")}</LinkButton>
      </div>
      {body}
    </section>
  );
}
