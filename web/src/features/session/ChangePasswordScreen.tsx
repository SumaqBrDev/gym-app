import { useMutation } from "@tanstack/react-query";
import { useState, type SubmitEvent } from "react";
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

  const mutation = useMutation({
    mutationFn: () => changeMyPassword({ currentPassword, newPassword }),
    onSuccess: () => signOut(SIGNED_OUT_URL),
  });

  const apiCode = mutation.error instanceof ApiError ? mutation.error.code : mutation.error ? "UNKNOWN" : null;
  const apiMessage = apiCode
    ? t([`session.passwordChange.${apiCode}`, `errors.${apiCode}`, "errors.UNKNOWN"])
    : null;
  const errorMessage = validationError ?? apiMessage;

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
          type="password"
          value={newPassword}
          onChange={(event) => setNewPassword(event.target.value)}
          autoComplete="new-password"
          required
        />
        {errorMessage ? (
          <p role="alert" className="text-body-md text-light-error">
            {errorMessage}
          </p>
        ) : null}
        <Button type="submit" disabled={mutation.isPending || mutation.isSuccess}>
          {mutation.isPending ? t("session.passwordChange.submitting") : t("session.passwordChange.submit")}
        </Button>
      </form>
    </Screen>
  );
}
