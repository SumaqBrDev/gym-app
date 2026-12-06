import { useMutation } from "@tanstack/react-query";
import { useRef, useState, type SubmitEvent } from "react";
import { useTranslation } from "react-i18next";
import { createGymAdmin, useResetGymAdminPassword } from "../../shared/api/generated/platform/platform";
import { Button } from "../../shared/ui/Button";
import { Dialog } from "../../shared/ui/Dialog";
import { TextField } from "../../shared/ui/TextField";
import { errorCodeOf } from "./apiErrors";
import { OneTimePassword } from "./OneTimePassword";

const USERNAME_PATTERN = /^[a-z0-9.]{3,30}$/;

interface GymRef {
  readonly id: string;
  readonly name: string;
}

interface DialogProps {
  readonly gym: GymRef;
  readonly onClose: () => void;
}

/**
 * Creates the gym's admin and shows the generated password once. Mutations use `gcTime: 0` so the password
 * never outlives this component in the query cache; closing the dialog unmounts it and drops the state.
 */
function CreateGymAdminDialog({ gym, onClose }: DialogProps) {
  const { t } = useTranslation();
  const [username, setUsername] = useState("");
  const [displayName, setDisplayName] = useState("");
  const [fieldErrors, setFieldErrors] = useState<{ username?: string; displayName?: string }>({});
  const [closeAttempted, setCloseAttempted] = useState(false);
  // One key per distinct submission: retries of the same request reuse it, an edited request gets a new one.
  const submission = useRef<{ key: string; fingerprint: string } | null>(null);

  const create = useMutation({
    mutationFn: ({ key, data }: { key: string; data: { username: string; displayName: string } }) =>
      createGymAdmin(gym.id, data, { headers: { "Idempotency-Key": key } }),
    gcTime: 0,
  });
  const reset = useResetGymAdminPassword({ mutation: { gcTime: 0 } });

  const createdUser = create.data?.user;
  const password = create.data?.initialPassword ?? reset.data?.newPassword;
  const errorCode = errorCodeOf(create.error ?? reset.error);
  const errorText = errorCode ? t([`errors.${errorCode}`, "errors.UNKNOWN"]) : null;

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = { username: username.trim().toLowerCase(), displayName: displayName.trim() };
    const errors = {
      username: USERNAME_PATTERN.test(data.username) ? undefined : t("platform.admins.usernameInvalid"),
      displayName: data.displayName ? undefined : t("platform.admins.displayNameRequired"),
    };
    setFieldErrors(errors);
    if (errors.username || errors.displayName) return;

    const fingerprint = JSON.stringify(data);
    if (submission.current?.fingerprint !== fingerprint) submission.current = { key: crypto.randomUUID(), fingerprint };
    create.mutate({ key: submission.current.key, data });
  }

  if (password && createdUser) {
    return (
      <Dialog title={t(create.data?.initialPassword ? "platform.admins.createdTitle" : "platform.admins.resetTitle")} onEscape={() => setCloseAttempted(true)}>
        <OneTimePassword username={createdUser.username} password={password} closeAttempted={closeAttempted} onSaved={onClose} />
      </Dialog>
    );
  }

  if (createdUser) {
    return (
      <Dialog title={t("platform.admins.replayTitle")} onEscape={onClose}>
        <p className="text-body-md text-light-on-surface">{t("platform.admins.replay", { username: createdUser.username })}</p>
        <p className="text-body-sm text-light-on-surface-variant">{t("platform.admins.resetWarning")}</p>
        {errorText ? <p role="alert" className="text-body-md text-light-error">{errorText}</p> : null}
        <div className="flex flex-wrap gap-gutter-sm">
          <Button type="button" autoFocus disabled={reset.isPending} onClick={() => reset.mutate({ id: createdUser.id })}>
            {t(reset.isPending ? "platform.admins.resetting" : "platform.admins.reset")}
          </Button>
          <Button type="button" variant="secondary" onClick={onClose}>{t("platform.admins.close")}</Button>
        </div>
      </Dialog>
    );
  }

  return (
    <Dialog title={t("platform.admins.title")} onEscape={onClose}>
      <form noValidate onSubmit={handleSubmit} className="flex flex-col gap-gutter-md">
        <p className="text-body-md text-light-on-surface-variant">{t("platform.admins.intro", { name: gym.name })}</p>
        <TextField label={t("platform.admins.username")} hint={t("platform.admins.usernameHint")} error={fieldErrors.username} value={username} onChange={(event) => setUsername(event.target.value)} autoComplete="off" autoCapitalize="none" spellCheck={false} />
        <TextField label={t("platform.admins.displayName")} error={fieldErrors.displayName} value={displayName} onChange={(event) => setDisplayName(event.target.value)} autoComplete="off" />
        {errorText ? <p role="alert" className="text-body-md text-light-error">{errorText}</p> : null}
        <div className="flex flex-wrap gap-gutter-sm">
          <Button type="submit" disabled={create.isPending}>{t(create.isPending ? "platform.admins.submitting" : "platform.admins.submit")}</Button>
          <Button type="button" variant="secondary" onClick={onClose}>{t("common.cancel")}</Button>
        </div>
      </form>
    </Dialog>
  );
}

/** Button that opens the create-admin dialog for `gym`; focus returns here when it closes. */
export function CreateGymAdminButton({ gym }: Readonly<{ gym: GymRef }>) {
  const { t } = useTranslation();
  const [open, setOpen] = useState(false);

  return (
    <>
      <Button type="button" variant="secondary" aria-label={t("platform.admins.createFor", { name: gym.name })} onClick={() => setOpen(true)}>
        {t("platform.admins.create")}
      </Button>
      {open ? <CreateGymAdminDialog gym={gym} onClose={() => setOpen(false)} /> : null}
    </>
  );
}
