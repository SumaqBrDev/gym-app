import { useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { useTranslation } from "react-i18next";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { useDeactivateUser } from "../../../shared/api/generated/identity/identity";
import type { ManagedUserDetail } from "../../../shared/api/generated/model";
import { Button } from "../../../shared/ui/Button";
import { Dialog } from "../../../shared/ui/Dialog";
import { invalidateUsers } from "./invalidateUsers";

/**
 * Deactivate a trainer or member after a confirmation. The server blocks the user at once and tries to ban the account
 * in the identity provider on a best-effort basis, so a `banned: false` answer is a success with a warning. Repeating
 * the request on a disabled user retries the ban, so the button stays available for them ("again").
 */
export function DeactivateUserButton({ user }: Readonly<{ user: ManagedUserDetail }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const [open, setOpen] = useState(false);
  const mutation = useDeactivateUser({ mutation: { onSuccess: () => invalidateUsers(queryClient, user.id) } });
  const errorCode = errorCodeOf(mutation.error);
  const close = () => {
    mutation.reset();
    setOpen(false);
  };
  // PENDING and FAILED accounts are still being provisioned: the server refuses them with a conflict.
  if (user.status !== "ACTIVE" && user.status !== "DISABLED") return null;

  return (
    <>
      <Button type="button" variant="secondary" onClick={() => setOpen(true)}>
        {t(user.status === "DISABLED" ? "admin.users.deactivate.again" : "admin.users.deactivate.button")}
      </Button>
      {open && mutation.data ? (
        <Dialog title={t("admin.users.deactivate.doneTitle")} onEscape={close}>
          <p className="text-body-md text-light-on-surface">{t("admin.users.deactivate.done", { username: user.username })}</p>
          {mutation.data.banned ? null : <p role="alert" className="rounded-md bg-light-error-container p-gutter-sm text-body-md text-light-on-error-container">{t("admin.users.deactivate.banWarning")}</p>}
          <div>
            <Button type="button" onClick={close}>{t("admin.users.deactivate.close")}</Button>
          </div>
        </Dialog>
      ) : null}
      {open && !mutation.data ? (
        <Dialog title={t("admin.users.deactivate.title")} onEscape={mutation.isPending ? () => undefined : close}>
          <p className="text-body-md text-light-on-surface">{t("admin.users.deactivate.intro", { username: user.username })}</p>
          {user.role === "TRAINER" ? <p className="text-body-md text-light-on-surface">{t("admin.users.deactivate.trainerNote")}</p> : null}
          {errorCode ? <p role="alert" className="text-body-md text-light-error">{t([`errors.${errorCode}`, "errors.UNKNOWN"])}</p> : null}
          <div className="flex flex-wrap gap-gutter-sm">
            <Button type="button" disabled={mutation.isPending} onClick={() => mutation.mutate({ id: user.id })}>
              {t(mutation.isPending ? "admin.users.deactivate.confirming" : "admin.users.deactivate.confirm")}
            </Button>
            <Button type="button" variant="secondary" disabled={mutation.isPending} onClick={close}>{t("common.cancel")}</Button>
          </div>
        </Dialog>
      ) : null}
    </>
  );
}
