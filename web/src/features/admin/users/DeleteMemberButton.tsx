import { useQueryClient } from "@tanstack/react-query";
import { useState, type SubmitEvent } from "react";
import { useTranslation } from "react-i18next";
import { useNavigate } from "react-router";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { getGetUserQueryKey, useDeleteUser } from "../../../shared/api/generated/identity/identity";
import type { ManagedUserDetail } from "../../../shared/api/generated/model";
import { ApiError } from "../../../shared/api/mutator";
import { Button } from "../../../shared/ui/Button";
import { Dialog } from "../../../shared/ui/Dialog";
import { TextField } from "../../../shared/ui/TextField";
import { invalidateUsers } from "./invalidateUsers";

/** The API gives every conflict the code CONFLICT; only its detail tells that the identity provider already deleted the account. */
const ALREADY_DELETED_IN_PROVIDER = "already deleted in the identity provider";

function messageKeyOf(error: unknown): string | null {
  if (error instanceof ApiError && error.status === 409 && error.detail?.includes(ALREADY_DELETED_IN_PROVIDER)) return "admin.users.delete.partial";
  if (error instanceof ApiError && error.status === 503) return "admin.users.delete.unavailable";
  const code = errorCodeOf(error);
  return code ? `errors.${code}` : null;
}

/** Permanently deletes a member after typing their username; on success it returns to the members list. A failed attempt may be repeated. */
export function DeleteMemberButton({ user }: Readonly<{ user: ManagedUserDetail }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const [open, setOpen] = useState(false);
  const [typed, setTyped] = useState("");
  const mutation = useDeleteUser({
    mutation: {
      onSuccess: async () => {
        queryClient.removeQueries({ queryKey: getGetUserQueryKey(user.id) });
        await invalidateUsers(queryClient);
        void navigate("/admin/members");
      },
    },
  });
  const messageKey = messageKeyOf(mutation.error);
  const close = () => {
    mutation.reset();
    setTyped("");
    setOpen(false);
  };

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    if (typed.trim() === user.username) mutation.mutate({ id: user.id });
  }

  return (
    <>
      <Button type="button" variant="secondary" onClick={() => setOpen(true)}>{t("admin.users.delete.button")}</Button>
      {open ? (
        <Dialog title={t("admin.users.delete.title")} onEscape={mutation.isPending ? () => undefined : close}>
          <form noValidate onSubmit={handleSubmit} className="flex flex-col gap-gutter-md">
            <p className="text-body-md text-light-on-surface">{t("admin.users.delete.intro", { username: user.username })}</p>
            <TextField label={t("admin.users.delete.typeLabel", { username: user.username })} value={typed} onChange={(event) => setTyped(event.target.value)} autoComplete="off" autoCapitalize="none" spellCheck={false} />
            {messageKey ? <p role="alert" className="text-body-md text-light-error">{t([messageKey, "errors.UNKNOWN"])}</p> : null}
            <div className="flex flex-wrap gap-gutter-sm">
              <Button type="submit" disabled={mutation.isPending || typed.trim() !== user.username}>
                {t(mutation.isPending ? "admin.users.delete.confirming" : "admin.users.delete.confirm")}
              </Button>
              <Button type="button" variant="secondary" disabled={mutation.isPending} onClick={close}>{t("common.cancel")}</Button>
            </div>
          </form>
        </Dialog>
      ) : null}
    </>
  );
}
