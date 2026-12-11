import { keepPreviousData } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { useTranslation } from "react-i18next";
import { Link } from "react-router";
import { errorCodeOf } from "../../../shared/api/apiErrors";
import { useListUsers } from "../../../shared/api/generated/identity/identity";
import type { ListUsersParams, UserStatus } from "../../../shared/api/generated/model";
import { Button } from "../../../shared/ui/Button";
import { SelectField } from "../../../shared/ui/SelectField";
import { TextField } from "../../../shared/ui/TextField";
import { useDebouncedValue } from "../../../shared/ui/useDebouncedValue";
import { CreateUserButton } from "./CreateUserButton";
import { ROUTE_OF, type ManagedRole } from "./roles";

const PAGE_SIZE = 20;
const SEARCH_DEBOUNCE_MS = 300;
const STATUSES: readonly UserStatus[] = ["ACTIVE", "PENDING", "DISABLED", "FAILED", "AWAITING_APPROVAL", "REJECTED"];

/** `/admin/members` and `/admin/trainers`: the gym's users of one role, filterable by status and search text, paged by limit/offset. */
export function UsersPage({ role }: Readonly<{ role: ManagedRole }>) {
  const { t } = useTranslation();
  const [status, setStatus] = useState<UserStatus | "">("");
  const [search, setSearch] = useState("");
  const [offset, setOffset] = useState(0);
  const q = useDebouncedValue(search.trim(), SEARCH_DEBOUNCE_MS);
  // A new (debounced) query starts again from the first page; typing alone does not move the page.
  const [pagedQuery, setPagedQuery] = useState(q);
  if (pagedQuery !== q) {
    setPagedQuery(q);
    setOffset(0);
  }
  const params: ListUsersParams = { role, limit: PAGE_SIZE, offset, ...(status ? { status } : {}), ...(q ? { q } : {}) };
  const { data, error, refetch } = useListUsers(params, { query: { placeholderData: keepPreviousData } });
  const code = errorCodeOf(error);
  const pastTheEnd = data !== undefined && data.items.length === 0 && data.total > 0 && data.offset > 0;
  const lastPageOffset = data ? Math.floor((data.total - 1) / PAGE_SIZE) * PAGE_SIZE : 0;
  // Rows were removed while paging: an empty page beyond the first falls back to the last page that has rows. Only a
  // response for the current offset counts: with keepPreviousData the shown data may belong to an earlier request.
  const settled = data !== undefined && data.offset === offset;
  useEffect(() => {
    if (pastTheEnd && settled) setOffset(Math.min(lastPageOffset, Math.max(0, offset - PAGE_SIZE)));
  }, [pastTheEnd, settled, lastPageOffset, offset]);
  const filtered = status !== "" || q !== "";

  let body;
  if (data && !pastTheEnd) {
    body = data.items.length === 0 ? (
      <p className="text-body-md text-light-on-surface-variant">{t(`admin.users.roles.${role}.${filtered ? "noResults" : "empty"}`)}</p>
    ) : (
      <>
        <ul aria-label={t(`admin.users.roles.${role}.title`)} className="divide-y divide-light-outline-variant border-y border-light-outline-variant">
          {data.items.map((user) => (
            <li key={user.id} className="flex flex-wrap items-center justify-between gap-gutter-sm py-gutter-sm">
              <Link to={`/admin/${ROUTE_OF[role]}/${user.id}`} className="flex min-h-12 flex-col justify-center gap-gutter-xs text-light-primary hover:underline">
                <span className="text-title-md font-title">{user.displayName}</span>
                <span className="font-mono text-mono-sm text-light-on-surface-variant">{user.username}</span>
              </Link>
              <span className="text-body-sm text-light-on-surface-variant">{t(`common.userStatus.${user.status}`)}</span>
            </li>
          ))}
        </ul>
        <div className="flex flex-wrap items-center justify-between gap-gutter-sm">
          <p role="status" className="text-body-sm text-light-on-surface-variant">
            {t("admin.users.list.range", { from: data.offset + 1, to: data.offset + data.items.length, total: data.total })}
          </p>
          <div className="flex gap-gutter-sm">
            <Button type="button" variant="secondary" disabled={data.offset === 0} onClick={() => setOffset(Math.max(0, data.offset - PAGE_SIZE))}>{t("admin.users.list.previous")}</Button>
            <Button type="button" variant="secondary" disabled={data.offset + data.items.length >= data.total} onClick={() => setOffset(data.offset + PAGE_SIZE)}>{t("admin.users.list.next")}</Button>
          </div>
        </div>
      </>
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
    <section className="flex flex-col gap-gutter-lg">
      <div className="flex flex-wrap items-center justify-between gap-gutter-md">
        <h1 className="font-headline text-headline-lg text-light-primary">{t(`admin.users.roles.${role}.title`)}</h1>
        <CreateUserButton role={role} />
      </div>
      <div className="grid gap-gutter-md md:max-w-2xl md:grid-cols-2">
        <TextField label={t("admin.users.list.search")} type="search" value={search} maxLength={100} onChange={(event) => setSearch(event.target.value)} />
        <SelectField label={t("admin.users.list.status")} value={status} onChange={(event) => { setStatus(event.target.value as UserStatus | ""); setOffset(0); }}>
          <option value="">{t("admin.users.list.statusAll")}</option>
          {STATUSES.map((value) => <option key={value} value={value}>{t(`common.userStatus.${value}`)}</option>)}
        </SelectField>
      </div>
      {body}
    </section>
  );
}
