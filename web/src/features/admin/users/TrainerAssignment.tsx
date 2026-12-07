import { keepPreviousData, useQueryClient } from "@tanstack/react-query";
import { useState, type SubmitEvent } from "react";
import { useTranslation } from "react-i18next";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { useAssignMemberTrainer, useGetUser, useListUsers } from "../../../shared/api/generated/identity/identity";
import type { ManagedUserDetail } from "../../../shared/api/generated/model";
import { Button } from "../../../shared/ui/Button";
import { SelectField } from "../../../shared/ui/SelectField";
import { TextField } from "../../../shared/ui/TextField";
import { useDebouncedValue } from "../../../shared/ui/useDebouncedValue";
import { invalidateUsers } from "./invalidateUsers";

const MAX_TRAINERS = 100;
const SEARCH_DEBOUNCE_MS = 300;

/**
 * Assigns a member to one ACTIVE trainer or clears the assignment. Trainers come from the users list (at most
 * {@link MAX_TRAINERS}, narrowed by a debounced search); when more exist the admin is told to search.
 */
export function TrainerAssignment({ user }: Readonly<{ user: ManagedUserDetail }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const [search, setSearch] = useState("");
  const [draft, setDraft] = useState<{ id: string; label: string } | null>(null);
  const q = useDebouncedValue(search.trim(), SEARCH_DEBOUNCE_MS);
  const { data: trainers } = useListUsers({ role: "TRAINER", status: "ACTIVE", limit: MAX_TRAINERS, ...(q ? { q } : {}) }, { query: { placeholderData: keepPreviousData } });
  const current = user.trainerId ?? "";
  const { data: currentTrainer } = useGetUser(current, { query: { enabled: current !== "" } });
  const mutation = useAssignMemberTrainer({ mutation: { onSuccess: async () => { await invalidateUsers(queryClient, user.id); setDraft(null); } } });
  const errorCode = errorCodeOf(mutation.error);
  const selected = draft?.id ?? current;
  const items = trainers?.items ?? [];
  // The assigned trainer may be outside the shown page or inactive: keep them selectable so the select reflects the truth.
  const currentMissing = current !== "" && !items.some((trainer) => trainer.id === current);
  // A trainer picked before a later search filtered them out keeps their option, so the select shows what submit sends.
  const draftMissing = draft !== null && draft.id !== "" && draft.id !== current && !items.some((trainer) => trainer.id === draft.id);
  const messageKey = errorCode === "VALIDATION_FAILED" ? "admin.users.trainerAssign.unavailable" : errorCode ? `errors.${errorCode}` : null;

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    mutation.mutate({ id: user.id, data: { trainerId: selected === "" ? null : selected } });
  }

  return (
    <form onSubmit={handleSubmit} className="flex max-w-xl flex-col gap-gutter-md">
      <h2 className="font-title text-title-md text-light-primary">{t("admin.users.trainerAssign.title")}</h2>
      <TextField label={t("admin.users.trainerAssign.search")} type="search" value={search} maxLength={100} onChange={(event) => setSearch(event.target.value)} autoComplete="off" />
      <SelectField label={t("admin.users.trainerAssign.select")} value={selected} onChange={(event) => { setDraft({ id: event.target.value, label: event.target.selectedOptions[0]?.text ?? "" }); mutation.reset(); }}>
        <option value="">{t("admin.users.trainerAssign.none")}</option>
        {currentMissing ? <option value={current}>{currentTrainer?.displayName ?? t("admin.users.detail.trainerAssigned")}</option> : null}
        {draftMissing ? <option value={draft.id}>{draft.label}</option> : null}
        {items.map((trainer) => <option key={trainer.id} value={trainer.id}>{trainer.displayName}</option>)}
      </SelectField>
      {trainers && trainers.items.length === 0 && q ? <p className="text-body-sm text-light-on-surface-variant">{t("admin.users.trainerAssign.noMatches")}</p> : null}
      {trainers && trainers.total > items.length && items.length > 0 ? <p className="text-body-sm text-light-on-surface-variant">{t("admin.users.trainerAssign.tooMany", { count: items.length })}</p> : null}
      {messageKey ? <p role="alert" className="text-body-md text-light-error">{t([messageKey, "errors.UNKNOWN"])}</p> : null}
      <div role="status" className="text-body-md text-light-on-surface">{mutation.isSuccess ? t("admin.users.trainerAssign.saved") : null}</div>
      <div>
        <Button type="submit" disabled={mutation.isPending || selected === current}>{t(mutation.isPending ? "admin.users.trainerAssign.saving" : "admin.users.trainerAssign.save")}</Button>
      </div>
    </form>
  );
}
