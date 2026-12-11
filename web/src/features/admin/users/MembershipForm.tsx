import { useQueryClient } from "@tanstack/react-query";
import { useState, type SubmitEvent } from "react";
import { useTranslation } from "react-i18next";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { useSetMemberMembership } from "../../../shared/api/generated/identity/identity";
import type { ManagedUserDetail } from "../../../shared/api/generated/model";
import { Button } from "../../../shared/ui/Button";
import { TextField } from "../../../shared/ui/TextField";
import { invalidateUsers } from "./invalidateUsers";
import { useGymTimeZone } from "./useGymTimeZone";
import { isValidDay, MAX_DAY, MIN_DAY, todayInZone } from "./membershipDays";

/** Sets the last day a member may write. A past date is accepted on purpose (it expires the membership) and gets a warning. */
export function MembershipForm({ user }: Readonly<{ user: ManagedUserDetail }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const timeZone = useGymTimeZone();
  const [day, setDay] = useState("");
  const [fieldError, setFieldError] = useState<string>();
  const mutation = useSetMemberMembership({ mutation: { onSuccess: async () => { await invalidateUsers(queryClient, user.id); setDay(""); } } });
  const errorCode = errorCodeOf(mutation.error);
  const valid = isValidDay(day);
  const isPast = valid && day < todayInZone(timeZone);

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    setFieldError(valid ? undefined : t("admin.users.membership.invalid"));
    if (valid) mutation.mutate({ id: user.id, data: { validUntil: day } });
  }

  return (
    <form noValidate onSubmit={handleSubmit} className="flex max-w-xl flex-col gap-gutter-md">
      <h2 className="font-title text-title-md text-light-primary">{t("admin.users.membership.title")}</h2>
      <TextField
        label={t("admin.users.membership.label")}
        hint={t("admin.users.membership.hint")}
        error={fieldError}
        type="date"
        min={MIN_DAY}
        max={MAX_DAY}
        value={day}
        onChange={(event) => { setDay(event.target.value); setFieldError(undefined); mutation.reset(); }}
      />
      {isPast ? <p className="rounded-md bg-light-error-container p-gutter-sm text-body-md text-light-on-error-container">{t("admin.users.membership.past")}</p> : null}
      {errorCode ? <p role="alert" className="text-body-md text-light-error">{t([`errors.${errorCode}`, "errors.UNKNOWN"])}</p> : null}
      <div role="status" className="text-body-md text-light-on-surface">{mutation.isSuccess ? t("admin.users.membership.saved") : null}</div>
      <div>
        <Button type="submit" disabled={mutation.isPending || day === ""}>{t(mutation.isPending ? "admin.users.membership.saving" : "admin.users.membership.save")}</Button>
      </div>
    </form>
  );
}
