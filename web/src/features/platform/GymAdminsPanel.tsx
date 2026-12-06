import { useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { useTranslation } from "react-i18next";
import { getListGymAdminsQueryKey, resetGymAdminPassword, useListGymAdmins } from "../../shared/api/generated/platform/platform";
import type { GymAdmin } from "../../shared/api/generated/model";
import { Button } from "../../shared/ui/Button";
import { ResetPasswordDialog } from "../../shared/ui/ResetPasswordDialog";
import { errorCodeOf } from "../../shared/api/apiErrors";

/** Admins of one gym with their status and a "generate new password" action (one-time display). */
export function GymAdminsPanel({ gymId }: Readonly<{ gymId: string }>) {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const { data, error, refetch } = useListGymAdmins(gymId);
  const [target, setTarget] = useState<GymAdmin | null>(null);
  const code = errorCodeOf(error);

  let body;
  if (data) {
    body = data.items.length === 0 ? (
      <p className="text-body-md text-light-on-surface-variant">{t("platform.admins.listEmpty")}</p>
    ) : (
      <ul className="divide-y divide-light-outline-variant border-y border-light-outline-variant">
        {data.items.map((admin) => (
          <li key={admin.id} className="flex flex-wrap items-center justify-between gap-gutter-sm py-gutter-sm">
            <div className="flex flex-col gap-gutter-xs">
              <span className="text-title-md font-title text-light-on-surface">{admin.displayName}</span>
              <span className="font-mono text-mono-sm text-light-on-surface-variant">{admin.username}</span>
              <span className="text-body-sm text-light-on-surface-variant">{t(`common.userStatus.${admin.status}`)}</span>
            </div>
            <Button type="button" variant="secondary" aria-label={t("platform.admins.resetFor", { username: admin.username })} onClick={() => setTarget(admin)}>
              {t("common.passwordReset.generate")}
            </Button>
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
    <section aria-labelledby="gym-admins-title" className="flex flex-col gap-gutter-sm">
      <h2 id="gym-admins-title" className="font-headline text-headline-md text-light-on-surface">{t("platform.admins.listTitle")}</h2>
      {body}
      {target ? (
        <ResetPasswordDialog
          key={target.id}
          username={target.username}
          reset={() => resetGymAdminPassword(target.id)}
          onClose={() => setTarget(null)}
          onDone={() => {
            void queryClient.invalidateQueries({ queryKey: getListGymAdminsQueryKey(gymId) });
            setTarget(null);
          }}
        />
      ) : null}
    </section>
  );
}
