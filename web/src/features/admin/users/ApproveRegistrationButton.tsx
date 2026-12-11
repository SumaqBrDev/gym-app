import { useQueryClient } from "@tanstack/react-query";
import { useState, type SubmitEvent } from "react";
import { useTranslation } from "react-i18next";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { useApproveRegistration } from "../../../shared/api/generated/identity/identity";
import type { ManagedUserDetail } from "../../../shared/api/generated/model";
import { Button } from "../../../shared/ui/Button";
import { Dialog } from "../../../shared/ui/Dialog";
import { TextField } from "../../../shared/ui/TextField";
import { invalidateUsers } from "./invalidateUsers";
import { isValidDay, MAX_DAY, MIN_DAY, oneMonthAfter } from "./membershipDays";
import { isRegistrationConflict } from "./registrationConflict";

/**
 * Approves a self-registered member after choosing their membership end date, prefilled one month from today.
 * A conflict (another admin already handled it) closes the dialog, refreshes the user and tells the page through `onConflict`.
 */
export function ApproveRegistrationButton({ user, onConflict }: Readonly<{ user: ManagedUserDetail; onConflict: () => void }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const [open, setOpen] = useState(false);
  const [day, setDay] = useState("");
  const [fieldError, setFieldError] = useState<string>();
  const close = () => {
    mutation.reset();
    setFieldError(undefined);
    setOpen(false);
  };
  const mutation = useApproveRegistration({
    mutation: {
      onSuccess: async () => {
        await invalidateUsers(queryClient, user.id);
        close();
      },
      onError: async (error) => {
        if (!isRegistrationConflict(error)) return;
        close();
        onConflict();
        await invalidateUsers(queryClient, user.id);
      },
    },
  });
  const errorCode = errorCodeOf(mutation.error);

  function openDialog() {
    setDay(oneMonthAfter());
    setOpen(true);
  }

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    const valid = isValidDay(day);
    setFieldError(valid ? undefined : t("admin.users.membership.invalid"));
    if (valid) mutation.mutate({ id: user.id, data: { membershipValidUntil: day } });
  }

  return (
    <>
      <Button type="button" onClick={openDialog}>{t("admin.users.approve.button")}</Button>
      {open ? (
        <Dialog title={t("admin.users.approve.title")} onEscape={mutation.isPending ? () => undefined : close}>
          <form noValidate onSubmit={handleSubmit} className="flex flex-col gap-gutter-md">
            <p className="text-body-md text-light-on-surface">{t("admin.users.approve.intro", { username: user.username })}</p>
            <TextField
              label={t("admin.users.approve.dateLabel")}
              hint={t("admin.users.approve.dateHint")}
              error={fieldError}
              type="date"
              min={MIN_DAY}
              max={MAX_DAY}
              value={day}
              onChange={(event) => { setDay(event.target.value); setFieldError(undefined); mutation.reset(); }}
            />
            {errorCode && !isRegistrationConflict(mutation.error) ? <p role="alert" className="text-body-md text-light-error">{t([`errors.${errorCode}`, "errors.UNKNOWN"])}</p> : null}
            <div className="flex flex-wrap gap-gutter-sm">
              <Button type="submit" disabled={mutation.isPending}>{t(mutation.isPending ? "admin.users.approve.confirming" : "admin.users.approve.confirm")}</Button>
              <Button type="button" variant="secondary" disabled={mutation.isPending} onClick={close}>{t("common.cancel")}</Button>
            </div>
          </form>
        </Dialog>
      ) : null}
    </>
  );
}
