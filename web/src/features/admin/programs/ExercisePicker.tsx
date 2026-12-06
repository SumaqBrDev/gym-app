import { keepPreviousData } from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { useListExercises } from "../../../shared/api/generated/catalog/catalog";
import type { Exercise } from "../../../shared/api/generated/model";
import { muscleGroupKey } from "../../../shared/catalog/labels";
import { Button } from "../../../shared/ui/Button";
import { TextField } from "../../../shared/ui/TextField";
import { useDebouncedValue } from "../../../shared/ui/useDebouncedValue";

const PAGE_SIZE = 20;
const SEARCH_DEBOUNCE_MS = 300;

/** Searchable catalog list (global and the gym's own exercises); picking one reports it and the owner closes the picker. */
export function ExercisePicker({ onPick, onClose }: Readonly<{ onPick: (exercise: Exercise) => void; onClose: () => void }>) {
  const { t } = useTranslation();
  const [search, setSearch] = useState("");
  const q = useDebouncedValue(search.trim(), SEARCH_DEBOUNCE_MS);
  const { data, error, refetch } = useListExercises({ limit: PAGE_SIZE, ...(q ? { q } : {}) }, { query: { placeholderData: keepPreviousData } });
  const searchRef = useRef<HTMLDivElement>(null);
  const code = errorCodeOf(error);

  useEffect(() => {
    searchRef.current?.querySelector("input")?.focus();
  }, []);

  return (
    <div className="flex flex-col gap-gutter-sm rounded-md border border-light-outline-variant p-gutter-sm">
      <div ref={searchRef}>
        <TextField label={t("admin.programs.builder.search")} type="search" value={search} maxLength={100} onChange={(event) => setSearch(event.target.value)} />
      </div>
      {data && data.items.length === 0 ? <p className="text-body-md text-light-on-surface-variant">{t("admin.programs.builder.noExercises")}</p> : null}
      {data?.items.map((exercise) => (
        <Button key={exercise.id} type="button" variant="secondary" className="flex flex-col items-start" aria-label={t("admin.programs.builder.pick", { name: exercise.name })} onClick={() => onPick(exercise)}>
          <span>{exercise.name}</span>
          <span className="text-body-sm text-light-on-surface-variant">{t(muscleGroupKey(exercise.muscleGroup))}</span>
        </Button>
      ))}
      {!data && !code ? <p aria-busy="true">{t("common.loading")}</p> : null}
      {code ? (
        <div className="flex flex-col items-start gap-gutter-sm">
          <p role="alert" className="text-body-md text-light-error">{t([`errors.${code}`, "errors.UNKNOWN"])}</p>
          <Button type="button" onClick={() => void refetch()}>{t("common.retry")}</Button>
        </div>
      ) : null}
      <div>
        <Button type="button" variant="secondary" onClick={onClose}>{t("admin.programs.builder.closeSearch")}</Button>
      </div>
    </div>
  );
}
