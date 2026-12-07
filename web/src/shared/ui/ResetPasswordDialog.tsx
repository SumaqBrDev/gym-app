import { useMutation } from "@tanstack/react-query";
import { useState } from "react";
import { useTranslation } from "react-i18next";
import { errorCodeOf } from "../api/apiErrors";
import { Button } from "./Button";
import { Dialog } from "./Dialog";
import { OneTimePassword } from "./OneTimePassword";
import { useNavigationGuard } from "./useNavigationGuard";

interface ResetPasswordDialogProps {
  readonly username: string;
  /** Calls the reset endpoint of the account being reset. */
  readonly reset: () => Promise<{ readonly newPassword: string }>;
  /** Dismissed before any password was generated. */
  readonly onClose: () => void;
  /** The user confirmed the password was stored; the owner refreshes what it affects and closes. */
  readonly onDone: () => void;
}

/**
 * Confirm, regenerate and show the new password once. `gcTime: 0` keeps it out of the query cache after unmount,
 * and the dialog cannot be dismissed while the request is in flight or while the password is the only copy.
 */
export function ResetPasswordDialog({ username, reset, onClose, onDone }: ResetPasswordDialogProps) {
  const { t } = useTranslation();
  const [closeAttempted, setCloseAttempted] = useState(false);
  const mutation = useMutation({ mutationFn: reset, gcTime: 0 });
  const errorCode = errorCodeOf(mutation.error);
  // In flight, or once the password exists and is the only copy, leaving the page would lose it.
  const backAttempted = useNavigationGuard(mutation.isPending || mutation.data !== undefined);

  if (mutation.data) {
    return (
      <Dialog title={t("common.passwordReset.doneTitle")} onEscape={() => setCloseAttempted(true)}>
        <OneTimePassword username={username} password={mutation.data.newPassword} warning={t("common.passwordReset.warning")} closeAttempted={closeAttempted || backAttempted} onSaved={onDone} />
      </Dialog>
    );
  }

  return (
    <Dialog title={t("common.passwordReset.title")} onEscape={mutation.isPending ? () => undefined : onClose}>
      <p className="text-body-md text-light-on-surface">{t("common.passwordReset.intro", { username })}</p>
      {errorCode ? <p role="alert" className="text-body-md text-light-error">{t([`errors.${errorCode}`, "errors.UNKNOWN"])}</p> : null}
      <div className="flex flex-wrap gap-gutter-sm">
        <Button type="button" disabled={mutation.isPending} onClick={() => mutation.mutate()}>
          {t(mutation.isPending ? "common.passwordReset.generating" : "common.passwordReset.generate")}
        </Button>
        <Button type="button" variant="secondary" disabled={mutation.isPending} onClick={onClose}>{t("common.cancel")}</Button>
      </div>
    </Dialog>
  );
}
