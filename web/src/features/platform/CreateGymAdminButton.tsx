import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useRef, useState, type SubmitEvent } from "react";
import { useTranslation } from "react-i18next";
import { createGymAdmin, getGetGymQueryKey, getGetPlatformDashboardQueryKey, getListGymsQueryKey, useResetGymAdminPassword } from "../../shared/api/generated/platform/platform";
import { Button } from "../../shared/ui/Button";
import { Dialog } from "../../shared/ui/Dialog";
import { OneTimePassword } from "../../shared/ui/OneTimePassword";
import { TextField } from "../../shared/ui/TextField";
import { useNavigationGuard } from "../../shared/ui/useNavigationGuard";
import { errorCodeOf } from "../../shared/api/apiErrors";
import { isValidUsername } from "../../shared/username";


export interface GymRef {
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
export function CreateGymAdminDialog({ gym, onClose }: DialogProps) {
  const { t } = useTranslation();
  const [username, setUsername] = useState("");
  const [displayName, setDisplayName] = useState("");
  const [fieldErrors, setFieldErrors] = useState<{ username?: string; displayName?: string }>({});
  const [closeAttempted, setCloseAttempted] = useState(false);
  // One key per distinct request body for the dialog lifetime: any retry of a body (even after editing away and
  // back) reuses its original key, so the server can replay it; a different body never reuses a key.
  const keys = useRef(new Map<string, string>());
  const queryClient = useQueryClient();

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
      username: isValidUsername(data.username) ? undefined : t("platform.admins.usernameInvalid"),
      displayName: data.displayName ? undefined : t("platform.admins.displayNameRequired"),
    };
    setFieldErrors(errors);
    if (errors.username || errors.displayName) return;

    const fingerprint = JSON.stringify(data);
    let key = keys.current.get(fingerprint);
    if (!key) {
      key = crypto.randomUUID();
      keys.current.set(fingerprint, key);
    }
    create.mutate({ key, data });
  }

  /** Closes after something was created and refreshes the data it affects. Not done in onSuccess: a re-render there could unmount the password view. */
  function finish() {
    void queryClient.invalidateQueries({ queryKey: getGetPlatformDashboardQueryKey() });
    void queryClient.invalidateQueries({ queryKey: getGetGymQueryKey(gym.id) });
    void queryClient.invalidateQueries({ queryKey: getListGymsQueryKey() });
    onClose();
  }

  // While a request is in flight the dialog must not unmount: the one-time password would be lost.
  const busy = create.isPending || reset.isPending;
  const backAttempted = useNavigationGuard(busy || password !== undefined);
  const dismiss = busy ? () => undefined : onClose;

  if (password && createdUser) {
    return (
      <Dialog title={t(create.data?.initialPassword ? "platform.admins.createdTitle" : "platform.admins.resetTitle")} onEscape={() => setCloseAttempted(true)}>
        <OneTimePassword username={createdUser.username} password={password} closeAttempted={closeAttempted || backAttempted} onSaved={finish} />
      </Dialog>
    );
  }

  if (createdUser) {
    return (
      <Dialog title={t("platform.admins.replayTitle")} onEscape={busy ? dismiss : finish}>
        <p className="text-body-md text-light-on-surface">{t("platform.admins.replay", { username: createdUser.username })}</p>
        <p className="text-body-sm text-light-on-surface-variant">{t("platform.admins.resetWarning")}</p>
        {errorText ? <p role="alert" className="text-body-md text-light-error">{errorText}</p> : null}
        <div className="flex flex-wrap gap-gutter-sm">
          <Button type="button" autoFocus disabled={reset.isPending} onClick={() => reset.mutate({ id: createdUser.id })}>
            {t(reset.isPending ? "platform.admins.resetting" : "platform.admins.reset")}
          </Button>
          <Button type="button" variant="secondary" disabled={busy} onClick={finish}>{t("platform.admins.close")}</Button>
        </div>
      </Dialog>
    );
  }

  return (
    <Dialog title={t("platform.admins.title")} onEscape={dismiss}>
      <form noValidate onSubmit={handleSubmit} className="flex flex-col gap-gutter-md">
        <p className="text-body-md text-light-on-surface-variant">{t("platform.admins.intro", { name: gym.name })}</p>
        <TextField label={t("platform.admins.username")} hint={t("platform.admins.usernameHint")} error={fieldErrors.username} value={username} onChange={(event) => setUsername(event.target.value)} autoComplete="off" autoCapitalize="none" spellCheck={false} />
        <TextField label={t("platform.admins.displayName")} error={fieldErrors.displayName} value={displayName} onChange={(event) => setDisplayName(event.target.value)} autoComplete="off" />
        {errorText ? <p role="alert" className="text-body-md text-light-error">{errorText}</p> : null}
        <div className="flex flex-wrap gap-gutter-sm">
          <Button type="submit" disabled={create.isPending}>{t(create.isPending ? "platform.admins.submitting" : "platform.admins.submit")}</Button>
          <Button type="button" variant="secondary" disabled={busy} onClick={onClose}>{t("common.cancel")}</Button>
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
