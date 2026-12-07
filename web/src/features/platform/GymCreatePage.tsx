import { useQueryClient } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { useNavigate } from "react-router";
import { getListGymsQueryKey, useCreateGym } from "../../shared/api/generated/platform/platform";
import { errorCodeOf } from "../../shared/api/apiErrors";
import { GymForm } from "./GymForm";
import type { GymFormValues } from "./gymFormRules";

const EMPTY: GymFormValues = { code: "", name: "", language: "es", timezone: "", validUntil: "" };
const CODE_TAKEN = "GYM_CODE_TAKEN";

/** `/platform/gyms/new`: creates a gym; a taken code is reported on its field, everything else as a form error. */
export function GymCreatePage() {
  const { t } = useTranslation();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const mutation = useCreateGym({
    mutation: {
      onSuccess: async () => {
        await queryClient.invalidateQueries({ queryKey: getListGymsQueryKey() });
        void navigate("/platform/gyms", { state: { saved: true } });
      },
    },
  });
  const code = errorCodeOf(mutation.error);
  const codeTaken = code === CODE_TAKEN;

  return (
    <section className="flex flex-col gap-gutter-lg">
      <h1 className="font-headline text-headline-lg text-light-primary">{t("platform.gyms.form.createTitle")}</h1>
      <GymForm
        mode="create"
        initial={EMPTY}
        submitting={mutation.isPending}
        formError={code && !codeTaken ? t([`errors.${code}`, "errors.UNKNOWN"]) : null}
        codeError={codeTaken ? t("platform.gyms.form.errors.codeTaken") : undefined}
        onSubmit={(values) => mutation.mutate({ data: values })}
      />
    </section>
  );
}
