import { useMutation } from "@tanstack/react-query";
import { useCallback, useEffect, useState, type SubmitEvent } from "react";
import { useTranslation } from "react-i18next";
import { changeMyPassword } from "../../shared/api/generated/identity/identity";
import { ApiError } from "../../shared/api/mutator";
import { Button } from "../../shared/ui/Button";
import { Screen } from "../../shared/ui/Screen";
import { TextField } from "../../shared/ui/TextField";
import { useSignOut } from "../auth/useSignOut";

const MIN_LENGTH = 8;
const MAX_LENGTH = 128;
/** The backend signs out every session on success, so the user lands on login with this notice. */
const SIGNED_OUT_URL = "/?notice=password-changed";

/** Forced password change: the backend requires it while `mustChangePassword` is set. */
export function ChangePasswordScreen() {
  const { t } = useTranslation();
  const signOut = useSignOut();
  const [currentPassword, setCurrentPassword] = useState("");
  const [newPassword, setNewPassword] = useState("");
  const [validationError, setValidationError] = useState<string | null>(null);

  const [signOutFailure, setSignOutFailure] = useState<string | null>(null);

  /** Signs out and, when Clerk cannot, keeps the user informed with a retry instead of a dead screen. */
  const leave = useCallback(
    async (redirectUrl?: string) => {
      setSignOutFailure(null);
      const signedOut = await signOut(redirectUrl);
      if (!signedOut) setSignOutFailure(redirectUrl ?? "/");
    },
    [signOut],
  );

  const mutation = useMutation({
    mutationFn: () => changeMyPassword({ currentPassword, newPassword }),
    onSuccess: () => {
      setCurrentPassword("");
      setNewPassword("");
      return leave(SIGNED_OUT_URL);
    },
    onError: () => {
      setCurrentPassword("");
      setNewPassword("");
    },
  });

  const unauthenticated = mutation.error instanceof ApiError && mutation.error.status === 401;
  useEffect(() => {
    if (unauthenticated) void leave();
  }, [unauthenticated, leave]);

  const apiCode = mutation.error instanceof ApiError ? mutation.error.code : mutation.error ? "UNKNOWN" : null;
  const apiMessage = apiCode
    ? t([`session.passwordChange.${apiCode}`, `errors.${apiCode}`, "errors.UNKNOWN"])
    : null;
  const apiAlert = signOutFailure ? t("session.passwordChange.signOutFailed") : validationError ? null : apiMessage;

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    if (newPassword.length < MIN_LENGTH) return setValidationError(t("session.passwordChange.tooShort"));
    if (newPassword.length > MAX_LENGTH) return setValidationError(t("session.passwordChange.tooLong"));
    setValidationError(null);
    mutation.mutate();
  }

  return (
    <Screen title={t("session.passwordChange.title")}>
      <p className="text-body-md text-light-on-surface-variant">{t("session.passwordChange.intro")}</p>
      <form onSubmit={handleSubmit} className="flex flex-col gap-gutter-md" noValidate>
        <TextField
          label={t("session.passwordChange.currentPassword")}
          type="password"
          value={currentPassword}
          onChange={(event) => setCurrentPassword(event.target.value)}
          autoComplete="current-password"
          maxLength={MAX_LENGTH}
          required
        />
        <TextField
          label={t("session.passwordChange.newPassword")}
          hint={t("session.passwordChange.newPasswordHint")}
          error={validationError ?? undefined}
          type="password"
          value={newPassword}
          onChange={(event) => setNewPassword(event.target.value)}
          autoComplete="new-password"
          required
        />
        {apiAlert ? (
          <p role="alert" className="text-body-md text-light-error">
            {apiAlert}
          </p>
        ) : null}
        {signOutFailure ? (
          <Button type="button" variant="secondary" onClick={() => void leave(signOutFailure)}>
            {t("common.retry")}
          </Button>
        ) : null}
        <Button type="submit" disabled={mutation.isPending || mutation.isSuccess}>
          {mutation.isPending ? t("session.passwordChange.submitting") : t("session.passwordChange.submit")}
        </Button>
      </form>
      <Button variant="secondary" onClick={() => void leave()}>
        {t("common.signOut")}
      </Button>
    </Screen>
  );
}
