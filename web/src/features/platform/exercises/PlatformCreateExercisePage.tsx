import { useQueryClient } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { Link, useNavigate } from "react-router";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { useCreatePlatformExercise } from "../../../shared/api/generated/platform/platform";
import { invalidatePlatformExercises } from "./invalidatePlatformExercises";
import { PlatformExerciseForm } from "./PlatformExerciseForm";
import { toCreatePlatformRequest } from "./platformExerciseRequests";

/** `/platform/exercises/new`: creates a global exercise and goes back to the catalog. */
export function PlatformCreateExercisePage() {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const mutation = useCreatePlatformExercise({
    mutation: {
      onSuccess: async () => {
        await invalidatePlatformExercises(queryClient);
        void navigate("/platform/exercises");
      },
    },
  });
  const code = errorCodeOf(mutation.error);

  return (
    <section className="flex flex-col gap-gutter-lg">
      <Link to="/platform/exercises" className="inline-flex min-h-12 items-center text-body-md text-light-primary hover:underline">{t("platform.exercises.back")}</Link>
      <h1 className="font-headline text-headline-lg text-light-primary">{t("platform.exercises.form.createTitle")}</h1>
      <PlatformExerciseForm
        submitLabel={t("platform.exercises.form.create")}
        pending={mutation.isPending}
        error={code ? t([`errors.${code}`, "errors.UNKNOWN"]) : null}
        onSubmit={(values) => mutation.mutate({ data: toCreatePlatformRequest(values) })}
      />
    </section>
  );
}
