import { useQueryClient } from "@tanstack/react-query";
import { useState, type SubmitEvent } from "react";
import { useTranslation } from "react-i18next";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { useSetMemberMembership } from "../../../shared/api/generated/identity/identity";
import type { ManagedUserDetail } from "../../../shared/api/generated/model";
import { Button } from "../../../shared/ui/Button";
import { TextField } from "../../../shared/ui/TextField";
import { invalidateUsers } from "./invalidateUsers";

const MIN_DAY = "2000-01-01";
const MAX_DAY = "2100-12-31";
const DAY_PATTERN = /^\d{4}-\d{2}-\d{2}$/;

/** Today as `YYYY-MM-DD` in the browser's calendar; only used for a heads-up, the backend decides expiry. */
function todayLocal(): string {
  const now = new Date();
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, "0")}-${String(now.getDate()).padStart(2, "0")}`;
}

/** Sets the last day a member may write. A past date is accepted on purpose (it expires the membership) and gets a warning. */
export function MembershipForm({ user }: Readonly<{ user: ManagedUserDetail }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const [day, setDay] = useState("");
  const [fieldError, setFieldError] = useState<string>();
  const mutation = useSetMemberMembership({ mutation: { onSuccess: async () => { await invalidateUsers(queryClient, user.id); setDay(""); } } });
  const errorCode = errorCodeOf(mutation.error);
  const valid = DAY_PATTERN.test(day) && day >= MIN_DAY && day <= MAX_DAY;
  const isPast = valid && day < todayLocal();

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
