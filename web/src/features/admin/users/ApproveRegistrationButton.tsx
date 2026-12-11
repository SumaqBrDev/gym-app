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
import { useGymTimeZone } from "./useGymTimeZone";
import { isRegistrationConflict, type RegistrationResult } from "./registrationConflict";

/**
 * Approves a self-registered member after choosing their membership end date, prefilled one month from today in the gym's calendar.
 * The page is told when the dialog opens and, once the user is refreshed, how it ended (`done`, or `conflict` on a 409).
 */
export function ApproveRegistrationButton({ user, onOpen, onResult }: Readonly<{ user: ManagedUserDetail; onOpen: () => void; onResult: (result: RegistrationResult) => void }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const timeZone = useGymTimeZone();
  const [open, setOpen] = useState(false);
  const [day, setDay] = useState("");
  const [fieldError, setFieldError] = useState<string>();
  const mutation = useApproveRegistration({
    mutation: {
      onSuccess: async () => {
        await invalidateUsers(queryClient, user.id);
        close();
        onResult("done");
      },
      onError: async (error) => {
        if (!isRegistrationConflict(error)) return;
        close();
        // Wait for the fresh user so the page can tell "handled by another admin" from "changed, retry".
        await invalidateUsers(queryClient, user.id);
        onResult("conflict");
      },
    },
  });
  const close = () => {
    mutation.reset();
    setFieldError(undefined);
    setOpen(false);
  };
  const errorCode = errorCodeOf(mutation.error);

  function openDialog() {
    setDay(oneMonthAfter(timeZone));
    onOpen();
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
