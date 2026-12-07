import { useEffect, useRef, useState, type SubmitEvent } from "react";
import { useTranslation } from "react-i18next";
import { Link, useNavigate } from "react-router";
import { Button } from "../../../shared/ui/Button";
import { SelectField } from "../../../shared/ui/SelectField";
import { TextField } from "../../../shared/ui/TextField";
import { useReleasableNavigationGuard } from "../../../shared/ui/useNavigationGuard";
import { ExercisePicker } from "./ExercisePicker";
import { LIMITS, moveExercise, newExercise, validateDraft, type DraftDay, type DraftExercise, type DraftProgram } from "./programDraft";
import { WEEKDAYS, weekdayKey } from "./weekdays";

interface ProgramBuilderProps {
  readonly initial: DraftProgram;
  readonly submitLabel: string;
  readonly pending: boolean;
  /** Translated failure of the last attempt, shown as an alert. */
  readonly error?: string | null;
  /** When set, Save is disabled and this explains why (the program changed on the server). */
  readonly blockedReason?: string;
  /** Link shown under the error when the outcome is uncertain; following it releases the navigation guard first. */
  readonly recovery?: { readonly label: string; readonly to: string };
  /** `release` disarms the unsaved-changes guard and resolves once its history entry is gone: await it before navigating away. */
  readonly onSubmit: (draft: DraftProgram, release: () => Promise<void>) => void;
  readonly onCancel: (release: () => Promise<void>) => void;
  /** Called synchronously, in the handler that changes the draft, with whether it now differs from `initial`; for decisions that cannot wait for a render. */
  readonly onDraftChange?: (dirty: boolean) => void;
}

/** Create and edit form of a member's program: days by weekday, exercises picked from the catalog with sets and reps, reorder by buttons. */
export function ProgramBuilder({ initial, submitLabel, pending, error, blockedReason, recovery, onSubmit, onCancel, onDraftChange }: Readonly<ProgramBuilderProps>) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const [draft, setDraft] = useState(initial);
  const draftRef = useRef(initial);
  const [attempted, setAttempted] = useState(false);
  const [pickerWeekday, setPickerWeekday] = useState<number | null>(null);
  const [weekdayToAdd, setWeekdayToAdd] = useState("");
  const formRef = useRef<HTMLFormElement>(null);
  const focusAfter = useRef<string | null>(null);
  const dirty = JSON.stringify(draft) !== JSON.stringify(initial);
  const { release } = useReleasableNavigationGuard(dirty);
  useEffect(() => {
    if (focusAfter.current === null) return;
    formRef.current?.querySelector<HTMLElement>(`[data-focus="${focusAfter.current}"]`)?.focus();
    focusAfter.current = null;
  }, [draft]);
  const errors = attempted ? validateDraft(draft) : {};
  const message = (path: string) => (errors[path] ? t(`admin.programs.builder.errors.${errors[path]}`) : undefined);
  const available = WEEKDAYS.filter((weekday) => !draft.days.some((day) => day.weekday === weekday));
  const selected = available.includes(Number(weekdayToAdd)) ? weekdayToAdd : String(available[0] ?? "");

  /** Every change of the draft goes through here so the parent learns the dirtiness before any render. */
  const update = (change: (current: DraftProgram) => DraftProgram) => {
    draftRef.current = change(draftRef.current);
    onDraftChange?.(JSON.stringify(draftRef.current) !== JSON.stringify(initial));
    setDraft(draftRef.current);
  };
  const changeDay = (weekday: number, change: (day: DraftDay) => DraftDay) =>
    update((current) => ({ ...current, days: current.days.map((day) => (day.weekday === weekday ? change(day) : day)) }));
  const setExercise = (weekday: number, key: string, patch: Partial<DraftExercise>) =>
    changeDay(weekday, (day) => ({ ...day, exercises: day.exercises.map((exercise) => (exercise.key === key ? { ...exercise, ...patch } : exercise)) }));

  /** Moves a row and keeps focus where the user's hand is: the same direction button, or the opposite one when the row reached the edge. */
  const move = (weekday: number, exercises: readonly DraftExercise[], index: number, direction: -1 | 1) => {
    const target = index + direction;
    const atEdge = direction === -1 ? target === 0 : target === exercises.length - 1;
    const same = direction === -1 ? "up" : "down";
    const other = direction === -1 ? "down" : "up";
    const button = atEdge ? other : same;
    focusAfter.current = `${weekday}:${exercises[index]?.key}:${button}`;
    changeDay(weekday, (item) => moveExercise(item, index, direction));
  };
  /** Removes a row and focuses the next row's remove button, or the day's add button when it was the last. */
  const remove = (weekday: number, exercises: readonly DraftExercise[], index: number) => {
    const next = exercises[index + 1];
    focusAfter.current = next ? `${weekday}:${next.key}:remove` : `${weekday}:add`;
    changeDay(weekday, (item) => ({ ...item, exercises: item.exercises.filter((other) => other.key !== exercises[index]?.key) }));
  };

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    setAttempted(true);
    if (pending || blockedReason || Object.keys(validateDraft(draft)).length > 0) return;
    onSubmit(draft, release);
  }

  return (
    <form ref={formRef} noValidate onSubmit={handleSubmit} className="flex max-w-3xl flex-col gap-gutter-lg">
      <TextField label={t("admin.programs.builder.name")} value={draft.name} maxLength={LIMITS.name} error={message("name")} onChange={(event) => update((current) => ({ ...current, name: event.target.value }))} />
      {[...draft.days].sort((a, b) => a.weekday - b.weekday).map((day) => {
        const dayName = t(weekdayKey(day.weekday));
        return (
          <section key={day.weekday} aria-labelledby={`day-${day.weekday}`} className="flex flex-col gap-gutter-sm rounded-md border border-light-outline-variant p-gutter-md">
            <div className="flex flex-wrap items-center justify-between gap-gutter-sm">
              <h2 id={`day-${day.weekday}`} className="text-title-lg font-title text-light-on-surface">{dayName}</h2>
              <Button type="button" variant="secondary" aria-label={t("admin.programs.builder.removeDay", { day: dayName })} onClick={() => update((current) => ({ ...current, days: current.days.filter((item) => item.weekday !== day.weekday) }))}>{t("admin.programs.builder.remove")}</Button>
            </div>
            <TextField label={t("admin.programs.builder.dayLabel", { day: dayName })} value={day.label} maxLength={LIMITS.label} error={message(`label:${day.weekday}`)} onChange={(event) => changeDay(day.weekday, (item) => ({ ...item, label: event.target.value }))} />
            <ul className="flex flex-col gap-gutter-sm">
              {day.exercises.map((exercise, index) => (
                <li key={exercise.key} aria-label={exercise.name} className="flex flex-wrap items-start gap-gutter-sm">
                  <span className="min-w-40 flex-1 self-center text-body-md text-light-on-surface">{exercise.name}</span>
                  <TextField label={t("admin.programs.builder.sets", { name: exercise.name })} type="number" inputMode="numeric" min={1} max={LIMITS.sets} value={exercise.sets} error={message(`sets:${exercise.key}`)} onChange={(event) => setExercise(day.weekday, exercise.key, { sets: event.target.value })} />
                  <TextField label={t("admin.programs.builder.reps", { name: exercise.name })} type="number" inputMode="numeric" min={1} max={LIMITS.reps} value={exercise.reps} error={message(`reps:${exercise.key}`)} onChange={(event) => setExercise(day.weekday, exercise.key, { reps: event.target.value })} />
                  <div className="flex gap-gutter-xs self-end">
                    <Button type="button" variant="secondary" data-focus={`${day.weekday}:${exercise.key}:up`} disabled={index === 0} aria-label={t("admin.programs.builder.moveUp", { name: exercise.name })} onClick={() => move(day.weekday, day.exercises, index, -1)}>↑</Button>
                    <Button type="button" variant="secondary" data-focus={`${day.weekday}:${exercise.key}:down`} disabled={index === day.exercises.length - 1} aria-label={t("admin.programs.builder.moveDown", { name: exercise.name })} onClick={() => move(day.weekday, day.exercises, index, 1)}>↓</Button>
                    <Button type="button" variant="secondary" data-focus={`${day.weekday}:${exercise.key}:remove`} aria-label={t("admin.programs.builder.removeExercise", { name: exercise.name })} onClick={() => remove(day.weekday, day.exercises, index)}>{t("admin.programs.builder.remove")}</Button>
                  </div>
                </li>
              ))}
            </ul>
            {message(`exercises:${day.weekday}`) ? <p role="alert" className="text-body-sm text-light-error">{message(`exercises:${day.weekday}`)}</p> : null}
            {pickerWeekday === day.weekday ? (
              <ExercisePicker
                onClose={() => setPickerWeekday(null)}
                onPick={(exercise) => {
                  changeDay(day.weekday, (item) => ({ ...item, exercises: [...item.exercises, newExercise(exercise.id, exercise.name)] }));
                  setPickerWeekday(null);
                }}
              />
            ) : (
              <div>
                <Button type="button" variant="secondary" data-focus={`${day.weekday}:add`} onClick={() => setPickerWeekday(day.weekday)}>{t("admin.programs.builder.addExercise", { day: dayName })}</Button>
              </div>
            )}
          </section>
        );
      })}
      {message("days") ? <p role="alert" className="text-body-sm text-light-error">{message("days")}</p> : null}
      {available.length > 0 ? (
        <div className="flex flex-wrap items-end gap-gutter-sm">
          <SelectField label={t("admin.programs.builder.weekdayToAdd")} value={selected} onChange={(event) => setWeekdayToAdd(event.target.value)}>
            {available.map((weekday) => <option key={weekday} value={weekday}>{t(weekdayKey(weekday))}</option>)}
          </SelectField>
          <Button type="button" variant="secondary" onClick={() => { update((current) => ({ ...current, days: [...current.days, { weekday: Number(selected), label: "", exercises: [] }] })); setWeekdayToAdd(""); }}>{t("admin.programs.builder.addDay")}</Button>
        </div>
      ) : null}
      {blockedReason ? <p role="status" className="text-body-md text-light-on-secondary-container">{blockedReason}</p> : null}
      {error ? <p role="alert" className="text-body-md text-light-error">{error}</p> : null}
      {error && recovery ? (
        <Link to={recovery.to} className="self-start text-body-md text-light-primary underline" onClick={(event) => { event.preventDefault(); void release().then(() => navigate(recovery.to, { replace: true })); }}>{recovery.label}</Link>
      ) : null}
      <div className="flex flex-wrap gap-gutter-sm">
        <Button type="submit" disabled={pending || Boolean(blockedReason)}>{submitLabel}</Button>
        <Button type="button" variant="secondary" disabled={pending} onClick={() => onCancel(release)}>{t("common.cancel")}</Button>
      </div>
    </form>
  );
}
