import { useQueryClient } from "@tanstack/react-query";
import { useEffect, useRef, useState, type ReactNode, type SubmitEvent } from "react";
import { useTranslation } from "react-i18next";
import { Link, Navigate, useParams } from "react-router";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { getGetUserQueryKey, resetUserPassword, useGetUser, useUpdateUser } from "../../../shared/api/generated/identity/identity";
import type { ManagedUserDetail } from "../../../shared/api/generated/model";
import { formatDay } from "../../../shared/formatDay";
import { Button } from "../../../shared/ui/Button";
import { ResetPasswordDialog } from "../../../shared/ui/ResetPasswordDialog";
import { TextField } from "../../../shared/ui/TextField";
import { MemberPrograms } from "../programs/MemberPrograms";
import { TrainerAssignment } from "./TrainerAssignment";
import { MembershipForm } from "./MembershipForm";
import { DeleteMemberButton } from "./DeleteMemberButton";
import { ApproveRegistrationButton } from "./ApproveRegistrationButton";
import { RejectRegistrationButton } from "./RejectRegistrationButton";
import { DeactivateUserButton } from "./DeactivateUserButton";
import { invalidateUsers } from "./invalidateUsers";
import type { RegistrationResult } from "./registrationConflict";
import { ROUTE_OF, type ManagedRole } from "./roles";

const MAX_DISPLAY_NAME_LENGTH = 100;

function Field({ label, children }: Readonly<{ label: string; children: ReactNode }>) {
  return (
    <div className="flex flex-col gap-gutter-xs">
      <dt className="text-body-sm text-light-on-surface-variant">{label}</dt>
      <dd className="text-body-md text-light-on-surface">{children}</dd>
    </div>
  );
}

/** The member's trainer by name; the detail only carries the id, so the trainer is fetched. */
function TrainerName({ trainerId }: Readonly<{ trainerId: string | null | undefined }>) {
  const { t } = useTranslation();
  const { data } = useGetUser(trainerId ?? "", { query: { enabled: Boolean(trainerId) } });
  if (!trainerId) return <>{t("admin.users.detail.trainerNone")}</>;
  return <>{data?.displayName ?? t("admin.users.detail.trainerAssigned")}</>;
}

function RenameForm({ user }: Readonly<{ user: ManagedUserDetail }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const [draft, setDraft] = useState<string | null>(null);
  const [fieldError, setFieldError] = useState<string>();
  const mutation = useUpdateUser({
    mutation: {
      onSuccess: async () => {
        await invalidateUsers(queryClient, user.id);
        setDraft(null);
      },
    },
  });
  const errorCode = errorCodeOf(mutation.error);
  const value = draft ?? user.displayName;
  const trimmed = value.trim();

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    const invalid = trimmed === "" ? "displayNameRequired" : trimmed.length > MAX_DISPLAY_NAME_LENGTH ? "displayNameTooLong" : null;
    setFieldError(invalid ? t(`admin.users.detail.${invalid}`) : undefined);
    if (!invalid) mutation.mutate({ id: user.id, data: { displayName: trimmed } });
  }

  return (
    <form noValidate onSubmit={handleSubmit} className="flex max-w-xl flex-col gap-gutter-md">
      <TextField label={t("admin.users.detail.displayName")} error={fieldError} value={value} onChange={(event) => { setDraft(event.target.value); mutation.reset(); }} autoComplete="off" />
      {errorCode ? <p role="alert" className="text-body-md text-light-error">{t([`errors.${errorCode}`, "errors.UNKNOWN"])}</p> : null}
      <div role="status" className="text-body-md text-light-on-surface">{mutation.isSuccess ? t("admin.users.detail.saved") : null}</div>
      <div>
        <Button type="submit" disabled={mutation.isPending || trimmed === user.displayName}>
          {t(mutation.isPending ? "admin.users.detail.saving" : "admin.users.detail.save")}
        </Button>
      </div>
    </form>
  );
}

/** `/admin/members/:id` and `/admin/trainers/:id`: read the account, rename it and regenerate its password. */
export function UserDetailPage({ role }: Readonly<{ role: ManagedRole }>) {
  const { t, i18n } = useTranslation();
  const queryClient = useQueryClient();
  const { id = "" } = useParams();
  const { data: user, error, refetch } = useGetUser(id);
  const [resetting, setResetting] = useState(false);
  // A 409 on approve or reject: the id it happened for, so the notice never leaks to another user.
  const [conflictFor, setConflictFor] = useState<string | null>(null);
  const headingRef = useRef<HTMLHeadingElement>(null);
  const noticeRef = useRef<HTMLParagraphElement>(null);
  // Navigating to another user forgets the notice.
  if (conflictFor !== null && conflictFor !== id) setConflictFor(null);
  const hasConflict = conflictFor === id;
  // The approve and reject buttons unmount when the status changes, which drops focus on the page body: move it to the notice or the heading.
  const [headingFocusRequest, setHeadingFocusRequest] = useState(0);
  useEffect(() => {
    if (hasConflict) noticeRef.current?.focus();
  }, [hasConflict]);
  // Focus is moved from an effect so it lands after the dialog unmounted and gave focus back to its (removed) trigger.
  useEffect(() => {
    if (headingFocusRequest > 0) headingRef.current?.focus();
  }, [headingFocusRequest]);
  const back = (
    <Link to={`/admin/${ROUTE_OF[role]}`} className="inline-flex min-h-12 items-center text-body-md font-label text-light-primary underline-offset-4 hover:underline">
      {t(`admin.users.roles.${role}.back`)}
    </Link>
  );

  if (!user) {
    const code = errorCodeOf(error);
    if (!code) return <p aria-busy="true">{t("common.loading")}</p>;
    return (
      <div className="flex flex-col items-start gap-gutter-md">
        <p role="alert" className="text-body-md text-light-error">{t([`errors.${code}`, "errors.UNKNOWN"])}</p>
        <Button type="button" onClick={() => void refetch()}>{t("common.retry")}</Button>
        {back}
      </div>
    );
  }
  if ((user.role === "MEMBER" || user.role === "TRAINER") && user.role !== role) {
    return <Navigate to={`/admin/${ROUTE_OF[user.role]}/${user.id}`} replace />;
  }

  const awaitingApproval = user.status === "AWAITING_APPROVAL";
  const onResult = (result: RegistrationResult) => {
    if (result === "conflict") setConflictFor(id);
    else setHeadingFocusRequest((n) => n + 1);
  };
  // A request that is awaiting approval or was rejected has no account in the provider yet, so account actions do not apply.
  const inApprovalFlow = awaitingApproval || user.status === "REJECTED";

  return (
    <section className="flex flex-col gap-gutter-lg">
      {back}
      <div className="flex flex-wrap items-center justify-between gap-gutter-md">
        <h1 ref={headingRef} tabIndex={-1} className="font-headline text-headline-lg text-light-primary">{user.displayName}</h1>
        <div className="flex flex-wrap gap-gutter-sm">
          {awaitingApproval ? <ApproveRegistrationButton user={user} onOpen={() => setConflictFor(null)} onResult={onResult} /> : null}
          {awaitingApproval ? <RejectRegistrationButton user={user} onOpen={() => setConflictFor(null)} onResult={onResult} /> : null}
          {inApprovalFlow ? null : <Button type="button" variant="secondary" onClick={() => setResetting(true)}>{t("common.passwordReset.generate")}</Button>}
          <DeactivateUserButton user={user} />
          {user.role === "MEMBER" ? <DeleteMemberButton user={user} /> : null}
        </div>
      </div>
      {hasConflict ? <p ref={noticeRef} role="alert" tabIndex={-1} className="rounded-md bg-light-error-container p-gutter-sm text-body-md text-light-on-error-container">{t(awaitingApproval ? "admin.users.registrationChanged" : "admin.users.registrationConflict")}</p> : null}
      <dl className="grid gap-gutter-md md:grid-cols-2">
        <Field label={t("admin.users.detail.username")}><span className="font-mono text-mono-sm">{user.username}</span></Field>
        <Field label={t("admin.users.detail.status")}>{t(`common.userStatus.${user.status}`)}</Field>
        <Field label={t("admin.users.detail.mustChange")}>{t(user.mustChangePassword ? "admin.users.detail.yes" : "admin.users.detail.no")}</Field>
        {role === "MEMBER" ? (
          <>
            <Field label={t("admin.users.detail.trainer")}><TrainerName trainerId={user.trainerId} /></Field>
            <Field label={t("admin.users.detail.membershipUntil")}>{user.membershipValidUntil ? formatDay(user.membershipValidUntil, i18n.language) : t("admin.users.detail.notSet")}</Field>
          </>
        ) : null}
      </dl>
      <RenameForm key={user.id} user={user} />
      {role === "MEMBER" && !inApprovalFlow ? <TrainerAssignment key={`trainer-${user.id}`} user={user} /> : null}
      {role === "MEMBER" && !inApprovalFlow ? <MembershipForm key={`membership-${user.id}`} user={user} /> : null}
      {role === "MEMBER" && !inApprovalFlow ? <MemberPrograms key={`programs-${user.id}`} memberId={user.id} /> : null}
      {resetting ? (
        <ResetPasswordDialog
          username={user.username}
          reset={() => resetUserPassword(user.id)}
          onClose={() => setResetting(false)}
          onDone={() => {
            void queryClient.invalidateQueries({ queryKey: getGetUserQueryKey(user.id) });
            setResetting(false);
          }}
        />
      ) : null}
    </section>
  );
}
