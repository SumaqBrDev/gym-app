import { useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { useTranslation } from "react-i18next";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { useRetirePlatformExercise } from "../../../shared/api/generated/platform/platform";
import type { PlatformExercise } from "../../../shared/api/generated/model";
import { Button } from "../../../shared/ui/Button";
import { Dialog } from "../../../shared/ui/Dialog";
import { invalidatePlatformExercises } from "./invalidatePlatformExercises";
import { translationFor } from "./translationFor";

/** Retires a global exercise after a confirmation: it leaves every gym's catalog but whatever already uses it keeps it. */
export function RetirePlatformExerciseButton({ exercise }: Readonly<{ exercise: PlatformExercise }>) {
  const { t, i18n } = useTranslation();
  const queryClient = useQueryClient();
  const [open, setOpen] = useState(false);
  const mutation = useRetirePlatformExercise({
    mutation: {
      onSuccess: async () => {
        await invalidatePlatformExercises(queryClient);
        setOpen(false);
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
      <Button type="button" variant="secondary" onClick={() => setOpen(true)}>{t("platform.exercises.retire.button")}</Button>
      {open ? (
        <Dialog title={t("platform.exercises.retire.title")} onEscape={mutation.isPending ? () => undefined : close}>
          <div className="flex flex-col gap-gutter-md">
            <p className="text-body-md text-light-on-surface">{t("platform.exercises.retire.intro", { name: translationFor(exercise.translations, i18n.language).name })}</p>
            {code ? <p role="alert" className="text-body-md text-light-error">{t([`errors.${code}`, "errors.UNKNOWN"])}</p> : null}
            <div className="flex flex-wrap gap-gutter-sm">
              <Button type="button" disabled={mutation.isPending} onClick={() => mutation.mutate({ id: exercise.id })}>{t(mutation.isPending ? "platform.exercises.retire.confirming" : "platform.exercises.retire.confirm")}</Button>
              <Button type="button" variant="secondary" disabled={mutation.isPending} onClick={close}>{t("common.cancel")}</Button>
            </div>
          </div>
        </Dialog>
      ) : null}
    </>
  );
}
