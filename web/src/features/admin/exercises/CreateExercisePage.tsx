import { useQueryClient } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { Link, useNavigate } from "react-router";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { useCreateExercise } from "../../../shared/api/generated/catalog/catalog";
import { ExerciseForm } from "./ExerciseForm";
import { toCreateRequest } from "./exerciseRequests";
import { invalidateExercises } from "./invalidateExercises";

/** `/admin/exercises/new`: creates a custom exercise for the gym and opens it. */
export function CreateExercisePage() {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const mutation = useCreateExercise({
    mutation: {
      onSuccess: async (exercise) => {
        await invalidateExercises(queryClient);
        void navigate(`/admin/exercises/${exercise.id}`);
      },
    },
  });
  const code = errorCodeOf(mutation.error);

  return (
    <section className="flex flex-col gap-gutter-lg">
      <Link to="/admin/exercises" className="inline-flex min-h-12 items-center text-body-md text-light-primary hover:underline">{t("admin.exercises.back")}</Link>
      <h1 className="font-headline text-headline-lg text-light-primary">{t("admin.exercises.form.createTitle")}</h1>
      <ExerciseForm
        submitLabel={t("admin.exercises.form.create")}
        pending={mutation.isPending}
        error={code ? t([`errors.${code}`, "errors.UNKNOWN"]) : null}
        onSubmit={(values) => mutation.mutate({ data: toCreateRequest(values) })}
      />
    </section>
  );
}
