import { useQueryClient } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { useNavigate, useParams } from "react-router";
import { getGetGymQueryKey, getListGymsQueryKey, useGetGym, useUpdateGym } from "../../shared/api/generated/platform/platform";
import { Button } from "../../shared/ui/Button";
import { errorCodeOf } from "../../shared/api/apiErrors";
import { CreateGymAdminButton } from "./CreateGymAdminButton";
import { GymAdminsPanel } from "./GymAdminsPanel";
import { GymForm } from "./GymForm";
import { buildGymPatch } from "./gymFormRules";

/** `/platform/gyms/:id`: edits name, language, time zone and validity; the PATCH carries only what changed. */
export function GymEditPage() {
  const { t } = useTranslation();
  const { id = "" } = useParams();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const { data: gym, error, refetch } = useGetGym(id);
  const mutation = useUpdateGym({
    mutation: {
      onSuccess: async () => {
        await Promise.all([
          queryClient.invalidateQueries({ queryKey: getListGymsQueryKey() }),
          queryClient.invalidateQueries({ queryKey: getGetGymQueryKey(id) }),
        ]);
        void navigate("/platform/gyms", { state: { saved: true } });
      },
    },
  });
  const saveCode = errorCodeOf(mutation.error);

  if (!gym) {
    const code = errorCodeOf(error);
    if (!code) return <p aria-busy="true">{t("common.loading")}</p>;
    return (
      <div className="flex flex-col items-start gap-gutter-md">
        <p role="alert" className="text-body-md text-light-error">
          {t([`errors.${code}`, "errors.UNKNOWN"])}
        </p>
        <Button onClick={() => void refetch()}>{t("common.retry")}</Button>
      </div>
    );
  }

  return (
    <section className="flex flex-col gap-gutter-lg">
      <div className="flex flex-wrap items-center justify-between gap-gutter-md">
        <h1 className="font-headline text-headline-lg text-light-primary">{t("platform.gyms.form.editTitle")}</h1>
        <CreateGymAdminButton gym={{ id: gym.id, name: gym.name }} />
      </div>
      <GymForm
        mode="edit"
        initial={{ code: gym.code, name: gym.name, language: gym.language, timezone: gym.timezone, validUntil: gym.validUntil }}
        submitting={mutation.isPending}
        formError={saveCode ? t([`errors.${saveCode}`, "errors.UNKNOWN"]) : null}
        onSubmit={(values, baseline) => {
          // Diff against what the user started from so stale fields never overwrite another admin's change.
          const patch = buildGymPatch(baseline, values);
          // Nothing differs: an empty PATCH would be a pointless (or rejected) request.
          if (Object.keys(patch).length > 0) mutation.mutate({ id, data: patch });
        }}
      />
      <GymAdminsPanel key={gym.id} gymId={gym.id} />
    </section>
  );
}
