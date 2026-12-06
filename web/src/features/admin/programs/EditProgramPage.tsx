import { useQueryClient } from "@tanstack/react-query";
import { useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { Link, useLocation, useNavigate, useParams } from "react-router";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { ApiError } from "../../../shared/api/mutator";
import type { Program } from "../../../shared/api/generated/model";
import { useGetMemberProgram, useReplaceMemberProgram } from "../../../shared/api/generated/programs/programs";
import { Button } from "../../../shared/ui/Button";
import { invalidatePrograms } from "./invalidatePrograms";
import { ProgramBuilder } from "./ProgramBuilder";
import { fromProgram, toRequest, type DraftProgram } from "./programDraft";

/** Whether the outcome of a save is unknown: the connection or the server gave out. */
const isUncertain = (error: unknown) => error instanceof ApiError && (error.status === 0 || error.status >= 500);
/** What the builder edits of a program; two programs with the same content are the same copy. */
const contentOf = (program: Program) => JSON.stringify(fromProgram(program));

interface EditProgramProps {
  readonly memberId: string;
  readonly program: Program;
  /** The program no longer exists on the server; `program` is the last copy seen. */
  readonly deleted: boolean;
}

/**
 * The builder over a program the form was opened with. Saving replaces the whole program, so a change made elsewhere cannot be
 * merged: an untouched form adopts the new server copy, a dirty one keeps its edits, blocks Save and offers a reload.
 */
function EditProgram({ memberId, program, deleted }: Readonly<EditProgramProps>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const location = useLocation();
  const [snapshot, setSnapshot] = useState(program);
  const [formKey, setFormKey] = useState(0);
  // Read at the moment of deciding to adopt: the builder updates it in the handler that edits, ahead of any render or effect.
  const dirtyNow = useRef(false);
  const [leaving, setLeaving] = useState(false);
  const viewPath = `/admin/members/${memberId}/programs/${program.id}`;
  const mutation = useReplaceMemberProgram();
  const serverChanged = !leaving && contentOf(program) !== contentOf(snapshot);

  function adoptServerCopy() {
    setSnapshot(program);
    dirtyNow.current = false;
    setFormKey((key) => key + 1);
  }

  if (serverChanged && !dirtyNow.current) {
    adoptServerCopy();
    return null;
  }

  const code = errorCodeOf(mutation.error);
  let error: string | null = null;
  if (isUncertain(mutation.error)) error = t("admin.programs.builder.maybeNotSaved");
  else if (code) error = t([`errors.${code}`, "errors.UNKNOWN"]);

  /** The new content is in the caches before the builder's guard entry goes, so the view opens on it; Back then lands before the editor. */
  function save(draft: DraftProgram, release: () => Promise<void>) {
    mutation.mutate({ id: memberId, programId: program.id, data: toRequest(draft) }, {
      onSuccess: async () => {
        setLeaving(true);
        try {
          await invalidatePrograms(queryClient, memberId, program.id);
        } catch {
          // The caches refetch when the view mounts; a failed refresh must not trap the user in the editor.
        } finally {
          await release();
          void navigate(viewPath, { replace: true });
        }
      },
    });
  }

  /** Back to where the user came from when the editor was pushed on top of it; an editor opened directly is replaced. */
  async function cancel(release: () => Promise<void>) {
    await release();
    if (location.key === "default") void navigate(viewPath, { replace: true });
    else void navigate(-1);
  }

  let blockedReason: string | undefined;
  if (deleted) blockedReason = t("admin.programs.builder.deletedNotice");
  else if (serverChanged) blockedReason = t("admin.programs.builder.saveBlocked");

  return (
    <>
      {deleted ? <Link to={`/admin/members/${memberId}`} className="inline-flex min-h-12 items-center text-body-md text-light-primary hover:underline">{t("admin.programs.view.back")}</Link> : null}
      {serverChanged && !deleted ? (
        <div role="status" className="flex max-w-xl flex-wrap items-center gap-gutter-sm rounded-md bg-light-secondary-container p-gutter-sm text-body-md text-light-on-secondary-container">
          <span>{t("admin.programs.builder.staleNotice")}</span>
          <Button type="button" variant="secondary" onClick={() => { adoptServerCopy(); mutation.reset(); }}>{t("admin.programs.builder.reload")}</Button>
        </div>
      ) : null}
      <ProgramBuilder
        key={formKey}
        initial={fromProgram(snapshot)}
        submitLabel={t(mutation.isPending ? "admin.programs.builder.saving" : "admin.programs.builder.save")}
        pending={mutation.isPending}
        error={error}
        blockedReason={blockedReason}
        onCancel={(release) => void cancel(release)}
        onDraftChange={(isDirty) => { dirtyNow.current = isDirty; }}
        onSubmit={save}
      />
    </>
  );
}

/** `/admin/members/:id/programs/:programId/edit`: edits a program the staff assigned (source TRAINER) and saves it whole. */
export function EditProgramPage() {
  const { t } = useTranslation();
  const { id = "", programId = "" } = useParams();
  const { data: program, error } = useGetMemberProgram(id, programId);
  const code = errorCodeOf(error);
  const back = <Link to={`/admin/members/${id}`} className="inline-flex min-h-12 items-center text-body-md text-light-primary hover:underline">{t("admin.programs.view.back")}</Link>;

  if (!program) {
    return (
      <section className="flex flex-col items-start gap-gutter-md">
        {code ? <p role="alert" className="text-body-md text-light-error">{t([`errors.${code}`, "errors.UNKNOWN"])}</p> : <p aria-busy="true">{t("common.loading")}</p>}
        {back}
      </section>
    );
  }
  if (program.source !== "TRAINER") {
    return (
      <section className="flex flex-col items-start gap-gutter-md">
        <p className="text-body-md text-light-on-surface-variant">{t("admin.programs.view.readOnly")}</p>
        {back}
      </section>
    );
  }

  return (
    <section className="flex flex-col gap-gutter-lg">
      <h1 className="font-headline text-headline-lg text-light-primary">{t("admin.programs.builder.editTitle")}</h1>
      <EditProgram memberId={id} program={program} deleted={code === "NOT_FOUND"} />
    </section>
  );
}
