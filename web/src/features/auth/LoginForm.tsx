import { useSignIn } from "@clerk/react";
import { useEffect, useState, type ChangeEvent, type SubmitEvent } from "react";
import { useTranslation } from "react-i18next";
import { useNavigate } from "react-router";
import { Button } from "../../shared/ui/Button";
import { TextField } from "../../shared/ui/TextField";
import { composeIdentifier } from "./composeIdentifier";
import { clearSignOutReloadFlag, useSignOut } from "./useSignOut";

type Failure = "invalid" | "tooManyAttempts" | "unsupported";

interface LoginFormProps {
  /** One-off message shown above the form, for example after a forced password change. */
  readonly notice?: "passwordChanged" | "unsupported";
}

/** Maps any Clerk error to a generic message so the form never reveals which credential was wrong. */
function failureFor(error: { code?: string } | null | undefined): Failure {
  return error?.code === "too_many_requests" ? "tooManyAttempts" : "invalid";
}

/**
 * Two-field login (gym code + username) plus password. MVP accounts have no email, so a sign-in that
 * asks for a second factor or client trust is reported as unsupported instead of an email-code step.
 */
export function LoginForm({ notice }: LoginFormProps) {
  const { t } = useTranslation();
  const { signIn, errors, fetchStatus } = useSignIn();
  const navigate = useNavigate();
  const signOut = useSignOut();
  const [gymCode, setGymCode] = useState("");
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [failure, setFailure] = useState<Failure | null>(null);
  const [edited, setEdited] = useState(false);
  const submitting = fetchStatus === "fetching";

  // Reaching the login screen means the previous failure redirect worked, so re-arm the one-shot fallback.
  useEffect(() => {
    clearSignOutReloadFlag();
  }, []);

  const fieldFailed = Boolean(errors.fields.identifier || errors.fields.password);
  const shownFailure: Failure | null = edited ? null : (failure ?? (fieldFailed ? "invalid" : null));

  /** Editing any field dismisses the previous failure message. */
  function edit(update: (value: string) => void) {
    return (event: ChangeEvent<HTMLInputElement>) => {
      setEdited(true);
      update(event.target.value);
    };
  }

  async function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    setFailure(null);
    setEdited(false);

    const { error } = await signIn.password({ identifier: composeIdentifier(gymCode, username), password });
    if (error) {
      setFailure(failureFor(error));
      setPassword("");
      return;
    }

    if (signIn.status !== "complete") {
      // needs_second_factor, needs_client_trust and any other step are not supported for MVP.
      setFailure("unsupported");
      return;
    }

    clearSignOutReloadFlag();
    await signIn.finalize({
      navigate: ({ session, decorateUrl }) => {
        if (session?.currentTask) {
          // End the half-open session so a retry does not fail with "session exists".
          setFailure("unsupported");
          void signOut("/?notice=unsupported");
          return;
        }
        const target = decorateUrl("/");
        if (target.startsWith("http")) {
          window.location.href = target;
        } else {
          void navigate(target);
        }
      },
    });
  }

  return (
    <main className="mx-auto flex min-h-screen max-w-md flex-col justify-center gap-gutter-md px-page-margin">
      <h1 className="font-headline text-headline-lg text-light-primary">{t("auth.login.title")}</h1>
      {notice ? (
        <p role="status" className="rounded-md bg-light-secondary-container p-gutter-sm text-body-md text-light-on-secondary-container">
          {notice === "passwordChanged" ? t("auth.login.passwordChanged") : t("auth.errors.unsupported")}
        </p>
      ) : null}
      <form onSubmit={(event) => void handleSubmit(event)} className="flex flex-col gap-gutter-md" noValidate>
        <TextField
          label={t("auth.login.gymCode")}
          value={gymCode}
          onChange={edit(setGymCode)}
          autoComplete="organization"
          autoCapitalize="none"
          autoCorrect="off"
          spellCheck={false}
          required
        />
        <TextField
          label={t("auth.login.username")}
          value={username}
          onChange={edit(setUsername)}
          autoComplete="username"
          autoCapitalize="none"
          autoCorrect="off"
          spellCheck={false}
          required
        />
        <TextField
          label={t("auth.login.password")}
          type="password"
          value={password}
          onChange={edit(setPassword)}
          autoComplete="current-password"
          required
        />
        {shownFailure ? (
          <p role="alert" className="text-body-md text-light-error">
            {t(`auth.errors.${shownFailure}`)}
          </p>
        ) : null}
        <Button type="submit" disabled={submitting}>
          {submitting ? t("auth.login.submitting") : t("auth.login.submit")}
        </Button>
      </form>
    </main>
  );
}
