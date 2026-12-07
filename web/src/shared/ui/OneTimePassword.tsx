import { useState } from "react";
import { useTranslation } from "react-i18next";
import { Button } from "./Button";

interface OneTimePasswordProps {
  readonly username: string;
  readonly password: string;
  /** Overrides the default warning copy (which speaks of a gym admin). */
  readonly warning?: string;
  /** True after the user tried to dismiss the dialog without confirming. */
  readonly closeAttempted: boolean;
  /** The user confirms the password is stored somewhere safe; the owner then closes and wipes it. */
  readonly onSaved: () => void;
}

type CopyState = "idle" | "copied" | "failed";

/** Shows a generated password a single time with a copy action; it is never persisted or logged. */
export function OneTimePassword({ username, password, warning, closeAttempted, onSaved }: OneTimePasswordProps) {
  const { t } = useTranslation();
  const [copy, setCopy] = useState<CopyState>("idle");

  async function copyPassword() {
    try {
      await navigator.clipboard.writeText(password);
      setCopy("copied");
    } catch {
      // No clipboard permission (or no secure context): the user copies it by hand.
      setCopy("failed");
    }
  }

  return (
    <div className="flex flex-col gap-gutter-md">
      <p className="text-body-md text-light-on-surface">{t("platform.admins.password", { username })}</p>
      <code className="select-all break-all rounded-md bg-light-surface-container-high p-gutter-md font-mono text-mono-sm text-light-on-surface">{password}</code>
      <p className="rounded-md bg-light-error-container p-gutter-sm text-body-md text-light-on-error-container">{warning ?? t("platform.admins.warning")}</p>
      <div className="flex flex-wrap gap-gutter-sm">
        <Button type="button" variant="secondary" onClick={() => void copyPassword()}>
          {t("platform.admins.copy")}
        </Button>
        <Button type="button" autoFocus onClick={onSaved}>
          {t("platform.admins.saved")}
        </Button>
      </div>
      <div role="status" className="flex flex-col gap-gutter-xs text-body-sm text-light-on-surface-variant">
        {copy === "copied" ? <p>{t("platform.admins.copied")}</p> : null}
        {copy === "copied" ? <p>{t("platform.admins.clipboardHint")}</p> : null}
        {copy === "failed" ? <p>{t("platform.admins.copyFailed")}</p> : null}
      </div>
      {closeAttempted ? <p role="alert" className="text-body-md text-light-error">{t("platform.admins.closeBlocked")}</p> : null}
    </div>
  );
}
