import { useTranslation } from "react-i18next";
import { Link, useParams } from "react-router";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { useGetMemberProgram } from "../../../shared/api/generated/programs/programs";
import { LinkButton } from "../../../shared/ui/LinkButton";
import { DeleteProgramButton } from "./DeleteProgramButton";
import { ProgramBadges } from "./MemberPrograms";
import { weekdayKey } from "./weekdays";

/** `/admin/members/:id/programs/:programId`: the program's days Monday first, each exercise as sets x reps; retired exercises are marked. */
export function ProgramViewPage() {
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

  return (
    <section className="flex flex-col gap-gutter-lg">
      {back}
      <div className="flex flex-wrap items-center justify-between gap-gutter-md">
        <h1 className="font-headline text-headline-lg text-light-primary">{program.name}</h1>
        <ProgramBadges source={program.source} active={program.active} />
      </div>
      {program.source === "TRAINER" ? (
        <div className="flex flex-wrap gap-gutter-sm">
          <LinkButton to={`/admin/members/${id}/programs/${program.id}/edit`} variant="secondary">{t("admin.programs.view.edit")}</LinkButton>
          <DeleteProgramButton memberId={id} program={program} />
        </div>
      ) : (
        <p className="text-body-md text-light-on-surface-variant">{t("admin.programs.view.readOnly")}</p>
      )}
      <div className="flex flex-col gap-gutter-lg">
        {[...program.days].sort((a, b) => a.weekday - b.weekday).map((day) => (
          <article key={day.id} className="flex flex-col gap-gutter-sm">
            <h2 className="text-title-lg font-title text-light-on-surface">{t(weekdayKey(day.weekday))} · {day.label}</h2>
            <ol className="divide-y divide-light-outline-variant border-y border-light-outline-variant">
              {day.exercises.map((exercise) => (
                <li key={exercise.id} className="flex flex-wrap items-center justify-between gap-gutter-sm py-gutter-sm">
                  <span className="flex flex-wrap items-center gap-gutter-sm text-body-md text-light-on-surface">
                    {exercise.name ?? t("admin.programs.view.unnamed")}
                    {exercise.removed ? <span className="rounded-md border border-light-outline-variant px-gutter-sm text-body-sm text-light-on-surface-variant">{t("admin.programs.view.removed")}</span> : null}
                  </span>
                  <span className="font-mono text-mono-sm text-light-on-surface-variant">{exercise.sets} × {exercise.reps}</span>
                </li>
              ))}
            </ol>
          </article>
        ))}
      </div>
    </section>
  );
}
