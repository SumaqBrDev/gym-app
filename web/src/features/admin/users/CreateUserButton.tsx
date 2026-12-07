import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useRef, useState, type SubmitEvent } from "react";
import { useTranslation } from "react-i18next";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { isValidUsername } from "../../../shared/username";
import { createUser } from "../../../shared/api/generated/identity/identity";
import type { CreateUserRequest } from "../../../shared/api/generated/model";
import { Button } from "../../../shared/ui/Button";
import { Dialog } from "../../../shared/ui/Dialog";
import { OneTimePassword } from "../../../shared/ui/OneTimePassword";
import { TextField } from "../../../shared/ui/TextField";
import { useNavigationGuard } from "../../../shared/ui/useNavigationGuard";
import { invalidateUsers } from "./invalidateUsers";
import type { ManagedRole } from "./roles";

const DAY_PATTERN = /^\d{4}-\d{2}-\d{2}$/;

interface FieldErrors {
  username?: string;
  displayName?: string;
  membershipValidUntil?: string;
}

/**
 * Creates a trainer or member and shows the generated password once. The mutation uses `gcTime: 0` so the password never
 * outlives this component in the query cache; the dialog cannot be dismissed (or the page left) while the request is in
 * flight or the password is displayed.
 */
function CreateUserDialog({ role, onClose }: Readonly<{ role: ManagedRole; onClose: () => void }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const [username, setUsername] = useState("");
  const [displayName, setDisplayName] = useState("");
  const [validUntil, setValidUntil] = useState("");
  const [fieldErrors, setFieldErrors] = useState<FieldErrors>({});
  const [closeAttempted, setCloseAttempted] = useState(false);
  // One key per distinct request body for the dialog lifetime: a retry of a body reuses its key so the server can
  // replay it; a different body never reuses a key.
  const keys = useRef(new Map<string, string>());
  const create = useMutation({
    mutationFn: ({ key, data }: { key: string; data: CreateUserRequest }) => createUser(data, { headers: { "Idempotency-Key": key } }),
    gcTime: 0,
  });
  const errorCode = errorCodeOf(create.error);
  const password = create.data?.initialPassword;
  const backAttempted = useNavigationGuard(create.isPending || password !== undefined);

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    const data: CreateUserRequest = { username: username.trim().toLowerCase(), displayName: displayName.trim(), role, ...(role === "MEMBER" ? { membershipValidUntil: validUntil } : {}) };
    const errors: FieldErrors = {
      username: isValidUsername(data.username) ? undefined : t("admin.users.create.usernameInvalid"),
      displayName: data.displayName ? undefined : t("admin.users.create.displayNameRequired"),
      membershipValidUntil: role === "MEMBER" && !DAY_PATTERN.test(validUntil) ? t("admin.users.create.membershipRequired") : undefined,
    };
    setFieldErrors(errors);
    if (errors.username || errors.displayName || errors.membershipValidUntil) return;

    const fingerprint = JSON.stringify(data);
    let key = keys.current.get(fingerprint);
    if (!key) {
      key = crypto.randomUUID();
      keys.current.set(fingerprint, key);
    }
    create.mutate({ key, data });
  }

  /** Closes after something was created and refreshes the lists. Not done in onSuccess: a re-render there could unmount the password view. */
  function finish() {
    void invalidateUsers(queryClient);
    onClose();
  }

  if (create.data && password) {
    return (
      <Dialog title={t("admin.users.create.createdTitle")} onEscape={() => setCloseAttempted(true)}>
        <OneTimePassword username={create.data.user.username} password={password} warning={t("admin.users.create.warning")} closeAttempted={closeAttempted || backAttempted} onSaved={finish} />
      </Dialog>
    );
  }

  if (create.data) {
    return (
      <Dialog title={t("admin.users.create.replayTitle")} onEscape={finish}>
        <p className="text-body-md text-light-on-surface">{t("admin.users.create.replay", { username: create.data.user.username })}</p>
        <div>
          <Button type="button" autoFocus onClick={finish}>{t("admin.users.create.close")}</Button>
        </div>
      </Dialog>
    );
  }

  return (
    <Dialog title={t(`admin.users.roles.${role}.createTitle`)} onEscape={create.isPending ? () => undefined : onClose}>
      <form noValidate onSubmit={handleSubmit} className="flex flex-col gap-gutter-md">
        <p className="text-body-md text-light-on-surface-variant">{t(`admin.users.roles.${role}.createIntro`)}</p>
        <TextField label={t("admin.users.create.username")} hint={t("admin.users.create.usernameHint")} error={fieldErrors.username} value={username} onChange={(event) => setUsername(event.target.value)} autoComplete="off" autoCapitalize="none" spellCheck={false} />
        <TextField label={t("admin.users.create.displayName")} error={fieldErrors.displayName} value={displayName} onChange={(event) => setDisplayName(event.target.value)} autoComplete="off" maxLength={100} />
        {role === "MEMBER" ? (
          <TextField label={t("admin.users.create.membershipValidUntil")} type="date" error={fieldErrors.membershipValidUntil} value={validUntil} onChange={(event) => setValidUntil(event.target.value)} />
        ) : null}
        {errorCode ? <p role="alert" className="text-body-md text-light-error">{t([`errors.${errorCode}`, "errors.UNKNOWN"])}</p> : null}
        <div className="flex flex-wrap gap-gutter-sm">
          <Button type="submit" disabled={create.isPending}>{t(create.isPending ? "admin.users.create.submitting" : "admin.users.create.submit")}</Button>
          <Button type="button" variant="secondary" disabled={create.isPending} onClick={onClose}>{t("common.cancel")}</Button>
        </div>
      </form>
    </Dialog>
  );
}

/** Button that opens the create dialog for `role`; focus returns here when it closes. */
export function CreateUserButton({ role }: Readonly<{ role: ManagedRole }>) {
  const { t } = useTranslation();
  const [open, setOpen] = useState(false);

  return (
    <>
      <Button type="button" onClick={() => setOpen(true)}>{t(`admin.users.roles.${role}.create`)}</Button>
      {open ? <CreateUserDialog role={role} onClose={() => setOpen(false)} /> : null}
    </>
  );
}
