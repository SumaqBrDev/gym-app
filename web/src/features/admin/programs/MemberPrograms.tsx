import { useTranslation } from "react-i18next";
import { Link } from "react-router";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { useListMemberPrograms } from "../../../shared/api/generated/programs/programs";
import { Button } from "../../../shared/ui/Button";
import { LinkButton } from "../../../shared/ui/LinkButton";
import { weekdayKey } from "./weekdays";

/** Source and active badges shared by the list and the program view. */
export function ProgramBadges({ source, active }: Readonly<{ source: string; active: boolean }>) {
  const { t } = useTranslation();
  const badge = "rounded-md border border-light-outline-variant px-gutter-sm text-body-sm text-light-on-surface-variant";
  return (
    <span className="flex flex-wrap gap-gutter-xs">
      <span className={badge}>{t(`admin.programs.source.${source}`)}</span>
      {active ? <span className={badge}>{t("admin.programs.active")}</span> : null}
    </span>
  );
}

/** "Programs" section of the member detail: the member's programs (deleted ones are not listed), each linking to its view. */
export function MemberPrograms({ memberId }: Readonly<{ memberId: string }>) {
  const { t } = useTranslation();
  const { data, error, refetch } = useListMemberPrograms(memberId);
  const code = errorCodeOf(error);

  let body;
  if (data) {
    body = data.items.length === 0 ? (
      <p className="text-body-md text-light-on-surface-variant">{t("admin.programs.empty")}</p>
    ) : (
      <ul className="divide-y divide-light-outline-variant border-y border-light-outline-variant">
        {data.items.map((program) => (
          <li key={program.id} className="flex flex-wrap items-center justify-between gap-gutter-sm py-gutter-sm">
            <Link to={`/admin/members/${memberId}/programs/${program.id}`} className="flex min-h-12 flex-col justify-center gap-gutter-xs text-light-primary hover:underline">
              <span className="text-title-md font-title">{program.name}</span>
              <span className="text-body-sm text-light-on-surface-variant">{[...program.days].sort((a, b) => a.weekday - b.weekday).map((day) => t(weekdayKey(day.weekday))).join(", ")}</span>
            </Link>
            <ProgramBadges source={program.source} active={program.active} />
          </li>
        ))}
      </ul>
    );
  } else if (code) {
    body = (
      <div className="flex flex-col items-start gap-gutter-sm">
        <p role="alert" className="text-body-md text-light-error">{t([`errors.${code}`, "errors.UNKNOWN"])}</p>
        <Button type="button" onClick={() => void refetch()}>{t("common.retry")}</Button>
      </div>
    );
  } else {
    body = <p aria-busy="true">{t("common.loading")}</p>;
  }

  return (
    <section aria-labelledby="member-programs-title" className="flex flex-col gap-gutter-md">
      <div className="flex flex-wrap items-center justify-between gap-gutter-md">
        <h2 id="member-programs-title" className="font-headline text-headline-md text-light-primary">{t("admin.programs.title")}</h2>
        <LinkButton to={`/admin/members/${memberId}/programs/new`}>{t("admin.programs.new")}</LinkButton>
      </div>
      {body}
    </section>
  );
}
