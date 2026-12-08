import { keepPreviousData } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { useTranslation } from "react-i18next";
import { Link } from "react-router";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { useListExercises } from "../../../shared/api/generated/catalog/catalog";
import type { Equipment, ListExercisesParams, MuscleGroup } from "../../../shared/api/generated/model";
import { ExerciseThumbnail } from "../../../shared/catalog/ExerciseThumbnail";
import { EQUIPMENT, equipmentKey, MUSCLE_GROUPS, muscleGroupKey } from "../../../shared/catalog/labels";
import { Button } from "../../../shared/ui/Button";
import { LinkButton } from "../../../shared/ui/LinkButton";
import { SelectField } from "../../../shared/ui/SelectField";
import { TextField } from "../../../shared/ui/TextField";
import { useDebouncedValue } from "../../../shared/ui/useDebouncedValue";

const PAGE_SIZE = 20;
const SEARCH_DEBOUNCE_MS = 300;

/** `/admin/exercises`: the gym's catalog (global and custom exercises), filterable by muscle group, equipment and search text, paged by limit/offset. */
export function ExercisesPage() {
  const { t } = useTranslation();
  const [muscleGroup, setMuscleGroup] = useState<MuscleGroup | "">("");
  const [equipment, setEquipment] = useState<Equipment | "">("");
  const [search, setSearch] = useState("");
  const [offset, setOffset] = useState(0);
  const q = useDebouncedValue(search.trim(), SEARCH_DEBOUNCE_MS);
  // A new (debounced) query starts again from the first page; typing alone does not move the page.
  const [pagedQuery, setPagedQuery] = useState(q);
  if (pagedQuery !== q) {
    setPagedQuery(q);
    setOffset(0);
  }
  const params: ListExercisesParams = { limit: PAGE_SIZE, offset, ...(muscleGroup ? { muscleGroup } : {}), ...(equipment ? { equipment } : {}), ...(q ? { q } : {}) };
  const { data, error, refetch } = useListExercises(params, { query: { placeholderData: keepPreviousData } });
  const code = errorCodeOf(error);
  const pastTheEnd = data !== undefined && data.items.length === 0 && data.total > 0 && data.offset > 0;
  const lastPageOffset = data ? Math.floor((data.total - 1) / PAGE_SIZE) * PAGE_SIZE : 0;
  // Only a response for the current offset counts: with keepPreviousData the shown data may belong to an earlier request.
  const settled = data !== undefined && data.offset === offset;
  useEffect(() => {
    if (pastTheEnd && settled) setOffset(Math.min(lastPageOffset, Math.max(0, offset - PAGE_SIZE)));
  }, [pastTheEnd, settled, lastPageOffset, offset]);
  const filtered = muscleGroup !== "" || equipment !== "" || q !== "";

  let body;
  if (data && !pastTheEnd) {
    body = data.items.length === 0 ? (
      <p className="text-body-md text-light-on-surface-variant">{t(filtered ? "admin.exercises.noResults" : "admin.exercises.empty")}</p>
    ) : (
      <>
        <ul aria-label={t("admin.exercises.title")} className="divide-y divide-light-outline-variant border-y border-light-outline-variant">
          {data.items.map((exercise) => (
            <li key={exercise.id} className="flex flex-wrap items-center justify-between gap-gutter-sm py-gutter-sm">
              <Link to={`/admin/exercises/${exercise.id}`} className="flex min-h-12 items-center gap-gutter-sm text-light-primary hover:underline">
                <ExerciseThumbnail images={exercise.images ?? []} mediaType={exercise.mediaType} mediaUrl={exercise.mediaUrl} />
                <span className="flex flex-col justify-center gap-gutter-xs">
                  <span className="text-title-md font-title">{exercise.name}</span>
                  <span className="text-body-sm text-light-on-surface-variant">{t(muscleGroupKey(exercise.muscleGroup))} · {t(equipmentKey(exercise.equipment))}</span>
                </span>
              </Link>
              <span className="rounded-md border border-light-outline-variant px-gutter-sm text-body-sm text-light-on-surface-variant">
                {t(exercise.scope === "GLOBAL" ? "admin.exercises.global" : "admin.exercises.custom")}
              </span>
            </li>
          ))}
        </ul>
        <div className="flex flex-wrap items-center justify-between gap-gutter-sm">
          <p role="status" className="text-body-sm text-light-on-surface-variant">
            {t("admin.exercises.range", { from: data.offset + 1, to: data.offset + data.items.length, total: data.total })}
          </p>
          <div className="flex gap-gutter-sm">
            <Button type="button" variant="secondary" disabled={data.offset === 0} onClick={() => setOffset(Math.max(0, data.offset - PAGE_SIZE))}>{t("admin.exercises.previous")}</Button>
            <Button type="button" variant="secondary" disabled={data.offset + data.items.length >= data.total} onClick={() => setOffset(data.offset + PAGE_SIZE)}>{t("admin.exercises.next")}</Button>
          </div>
        </div>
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
        <h1 className="font-headline text-headline-lg text-light-primary">{t("admin.exercises.title")}</h1>
        <LinkButton to="/admin/exercises/new">{t("admin.exercises.new")}</LinkButton>
      </div>
      <div className="grid gap-gutter-md md:grid-cols-3">
        <TextField label={t("admin.exercises.search")} type="search" value={search} maxLength={100} onChange={(event) => setSearch(event.target.value)} />
        <SelectField label={t("admin.exercises.muscleGroup")} value={muscleGroup} onChange={(event) => { setMuscleGroup(event.target.value as MuscleGroup | ""); setOffset(0); }}>
          <option value="">{t("admin.exercises.muscleGroupAll")}</option>
          {MUSCLE_GROUPS.map((value) => <option key={value} value={value}>{t(muscleGroupKey(value))}</option>)}
        </SelectField>
        <SelectField label={t("admin.exercises.equipment")} value={equipment} onChange={(event) => { setEquipment(event.target.value as Equipment | ""); setOffset(0); }}>
          <option value="">{t("admin.exercises.equipmentAll")}</option>
          {EQUIPMENT.map((value) => <option key={value} value={value}>{t(equipmentKey(value))}</option>)}
        </SelectField>
      </div>
      {body}
    </section>
  );
}
