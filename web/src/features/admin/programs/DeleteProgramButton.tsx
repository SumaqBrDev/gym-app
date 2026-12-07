import { useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { useTranslation } from "react-i18next";
import { useNavigate } from "react-router";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import type { Program } from "../../../shared/api/generated/model";
import { getGetMemberProgramQueryKey, useDeleteMemberProgram } from "../../../shared/api/generated/programs/programs";
import { Button } from "../../../shared/ui/Button";
import { Dialog } from "../../../shared/ui/Dialog";
import { invalidateUsers } from "../users/invalidateUsers";
import { invalidatePrograms } from "./invalidatePrograms";

/** Deletes a program the staff assigned after a confirmation; the program is archived, and when the member followed it they are left without an active program. */
export function DeleteProgramButton({ memberId, program }: Readonly<{ memberId: string; program: Program }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const [open, setOpen] = useState(false);
  const mutation = useDeleteMemberProgram({
    mutation: {
      onSuccess: async () => {
        // Leave the view first so nothing observing the deleted program can refetch it.
        void navigate(`/admin/members/${memberId}`, { replace: true });
        queryClient.removeQueries({ queryKey: getGetMemberProgramQueryKey(memberId, program.id) });
        await Promise.all([invalidatePrograms(queryClient, memberId), invalidateUsers(queryClient, memberId)]);
      },
    },
  });
  const code = errorCodeOf(mutation.error);
  const close = () => {
    mutation.reset();
    setOpen(false);
  };

  return (
    <>
      <Button type="button" variant="secondary" onClick={() => setOpen(true)}>{t("admin.programs.delete.button")}</Button>
      {open ? (
        <Dialog title={t("admin.programs.delete.title")} onEscape={mutation.isPending ? () => undefined : close}>
          <div className="flex flex-col gap-gutter-md">
            <p className="text-body-md text-light-on-surface">{t("admin.programs.delete.intro", { name: program.name })}</p>
            {program.active ? <p role="status" className="text-body-md text-light-on-surface">{t("admin.programs.delete.activeWarning")}</p> : null}
            {code ? <p role="alert" className="text-body-md text-light-error">{code === "NOT_FOUND" ? t("admin.programs.delete.gone") : t([`errors.${code}`, "errors.UNKNOWN"])}</p> : null}
            <div className="flex flex-wrap gap-gutter-sm">
              <Button type="button" disabled={mutation.isPending} onClick={() => mutation.mutate({ id: memberId, programId: program.id })}>{t(mutation.isPending ? "admin.programs.delete.confirming" : "admin.programs.delete.confirm")}</Button>
              <Button type="button" variant="secondary" disabled={mutation.isPending} onClick={close}>{t("common.cancel")}</Button>
            </div>
          </div>
        </Dialog>
      ) : null}
    </>
  );
}
