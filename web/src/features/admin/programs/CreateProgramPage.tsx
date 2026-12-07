import { useQueryClient } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { useLocation, useNavigate, useParams } from "react-router";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { ApiError } from "../../../shared/api/mutator";
import { useCreateMemberProgram } from "../../../shared/api/generated/programs/programs";
import { invalidatePrograms } from "./invalidatePrograms";
import { ProgramBuilder } from "./ProgramBuilder";
import { toRequest, type DraftProgram } from "./programDraft";

/** A failed create whose outcome is unknown: the request may have been applied before the connection or the server gave out. */
const isUncertain = (error: unknown) => error instanceof ApiError && (error.status === 0 || error.status >= 500);

/** `/admin/members/:id/programs/new`: builds a program for the member (source TRAINER; the member chooses whether to follow it) and opens it. */
export function CreateProgramPage() {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const location = useLocation();
  const { id = "" } = useParams();
  const memberPath = `/admin/members/${id}`;
  const mutation = useCreateMemberProgram({
    mutation: {
      onError: (error) => {
        if (isUncertain(error)) void invalidatePrograms(queryClient, id);
      },
    },
  });
  const code = errorCodeOf(mutation.error);
  const uncertain = isUncertain(mutation.error);
  let error: string | null = null;
  if (uncertain) error = t("admin.programs.builder.maybeCreated");
  else if (code) error = t([`errors.${code}`, "errors.UNKNOWN"]);

  /** The builder's guard entry goes first; the new program replaces the builder entry so Back lands on the member. */
  function create(draft: DraftProgram, release: () => Promise<void>) {
    mutation.mutate({ id, data: toRequest(draft) }, {
      onSuccess: async (program) => {
        await invalidatePrograms(queryClient, id);
        await release();
        void navigate(`${memberPath}/programs/${program.id}`, { replace: true });
      },
    });
  }

  /** Back to where the user came from when the builder was pushed on top of it; a builder opened directly is replaced. */
  async function cancel(release: () => Promise<void>) {
    await release();
    if (location.key === "default") void navigate(memberPath, { replace: true });
    else void navigate(-1);
  }

  return (
    <section className="flex flex-col gap-gutter-lg">
      <h1 className="font-headline text-headline-lg text-light-primary">{t("admin.programs.builder.createTitle")}</h1>
      <ProgramBuilder
        initial={{ name: "", days: [] }}
        submitLabel={t(mutation.isPending ? "admin.programs.builder.saving" : "admin.programs.builder.create")}
        pending={mutation.isPending}
        error={error}
        recovery={uncertain ? { label: t("admin.programs.builder.checkPrograms"), to: memberPath } : undefined}
        onCancel={(release) => void cancel(release)}
        onSubmit={create}
      />
    </section>
  );
}
