import { useQueryClient } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { useNavigate, useParams } from "react-router";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { useCreateMemberProgram } from "../../../shared/api/generated/programs/programs";
import { invalidatePrograms } from "./invalidatePrograms";
import { ProgramBuilder } from "./ProgramBuilder";
import { toRequest } from "./programDraft";

/** `/admin/members/:id/programs/new`: builds a program for the member (source TRAINER; the member chooses whether to follow it) and opens it. */
export function CreateProgramPage() {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const { id = "" } = useParams();
  const mutation = useCreateMemberProgram({
    mutation: {
      onSuccess: async (program) => {
        await invalidatePrograms(queryClient, id);
        void navigate(`/admin/members/${id}/programs/${program.id}`);
      },
    },
  });
  const code = errorCodeOf(mutation.error);

  return (
    <section className="flex flex-col gap-gutter-lg">
      <h1 className="font-headline text-headline-lg text-light-primary">{t("admin.programs.builder.createTitle")}</h1>
      <ProgramBuilder
        initial={{ name: "", days: [] }}
        submitLabel={t(mutation.isPending ? "admin.programs.builder.saving" : "admin.programs.builder.create")}
        pending={mutation.isPending}
        error={code ? t([`errors.${code}`, "errors.UNKNOWN"]) : null}
        onCancel={() => void navigate(`/admin/members/${id}`)}
        onSubmit={(draft) => mutation.mutate({ id, data: toRequest(draft) })}
      />
    </section>
  );
}
