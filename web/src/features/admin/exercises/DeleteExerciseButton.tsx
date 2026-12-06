import { useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { useTranslation } from "react-i18next";
import { useNavigate } from "react-router";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { getGetExerciseQueryKey, useDeleteExercise } from "../../../shared/api/generated/catalog/catalog";
import type { Exercise } from "../../../shared/api/generated/model";
import { Button } from "../../../shared/ui/Button";
import { Dialog } from "../../../shared/ui/Dialog";
import { invalidateExercises } from "./invalidateExercises";

/** Deletes a custom exercise after a confirmation. The backend archives it instead when programs use it, and the copy says so. */
export function DeleteExerciseButton({ exercise }: Readonly<{ exercise: Exercise }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const [open, setOpen] = useState(false);
  const mutation = useDeleteExercise({
    mutation: {
      onSuccess: async () => {
        // Leave the detail page first so nothing observing the deleted id can refetch it.
        void navigate("/admin/exercises");
        queryClient.removeQueries({ queryKey: getGetExerciseQueryKey(exercise.id) });
        await invalidateExercises(queryClient);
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
      <Button type="button" variant="secondary" onClick={() => setOpen(true)}>{t("admin.exercises.delete.button")}</Button>
      {open ? (
        <Dialog title={t("admin.exercises.delete.title")} onEscape={mutation.isPending ? () => undefined : close}>
          <div className="flex flex-col gap-gutter-md">
            <p className="text-body-md text-light-on-surface">{t("admin.exercises.delete.intro", { name: exercise.name })}</p>
            {code ? <p role="alert" className="text-body-md text-light-error">{t([`errors.${code}`, "errors.UNKNOWN"])}</p> : null}
            <div className="flex flex-wrap gap-gutter-sm">
              <Button type="button" disabled={mutation.isPending} onClick={() => mutation.mutate({ id: exercise.id })}>{t(mutation.isPending ? "admin.exercises.delete.confirming" : "admin.exercises.delete.confirm")}</Button>
              <Button type="button" variant="secondary" disabled={mutation.isPending} onClick={close}>{t("common.cancel")}</Button>
            </div>
          </div>
        </Dialog>
      ) : null}
    </>
  );
}
