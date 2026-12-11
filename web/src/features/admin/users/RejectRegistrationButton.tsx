import { useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { useTranslation } from "react-i18next";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { useRejectRegistration } from "../../../shared/api/generated/identity/identity";
import type { ManagedUserDetail } from "../../../shared/api/generated/model";
import { Button } from "../../../shared/ui/Button";
import { Dialog } from "../../../shared/ui/Dialog";
import { invalidateUsers } from "./invalidateUsers";
import { isRegistrationConflict, type RegistrationResult } from "./registrationConflict";

/**
 * Rejects a self-registered member after a confirmation. A conflict (another admin already handled it) closes the
 * dialog, refreshes the user and tells the page through `onConflict`.
 */
export function RejectRegistrationButton({ user, onOpen, onResult }: Readonly<{ user: ManagedUserDetail; onOpen: () => void; onResult: (result: RegistrationResult) => void }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const [open, setOpen] = useState(false);
  const mutation = useRejectRegistration({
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
    setOpen(false);
  };
  const errorCode = errorCodeOf(mutation.error);

  return (
    <>
      <Button type="button" variant="secondary" onClick={() => { onOpen(); setOpen(true); }}>{t("admin.users.reject.button")}</Button>
      {open ? (
        <Dialog title={t("admin.users.reject.title")} onEscape={mutation.isPending ? () => undefined : close}>
          <p className="text-body-md text-light-on-surface">{t("admin.users.reject.intro", { username: user.username })}</p>
          {errorCode && !isRegistrationConflict(mutation.error) ? <p role="alert" className="text-body-md text-light-error">{t([`errors.${errorCode}`, "errors.UNKNOWN"])}</p> : null}
          <div className="flex flex-wrap gap-gutter-sm">
            <Button type="button" disabled={mutation.isPending} onClick={() => mutation.mutate({ id: user.id })}>
              {t(mutation.isPending ? "admin.users.reject.confirming" : "admin.users.reject.confirm")}
            </Button>
            <Button type="button" variant="secondary" disabled={mutation.isPending} onClick={close}>{t("common.cancel")}</Button>
          </div>
        </Dialog>
      ) : null}
    </>
  );
}
