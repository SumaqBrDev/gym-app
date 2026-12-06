import { useTranslation } from "react-i18next";
import { Button } from "../../shared/ui/Button";
import { Screen } from "../../shared/ui/Screen";
import { useSignOut } from "../auth/useSignOut";

/** Placeholder landing for `/admin`; the real pages arrive with the gym admin slices. */
export default function AdminHome() {
  const { t } = useTranslation();
  const signOut = useSignOut();

  return (
    <Screen title={t("admin.title")}>
      <p className="text-body-md text-light-on-surface-variant">{t("admin.placeholder")}</p>
      <Button variant="secondary" onClick={() => void signOut()}>
        {t("common.signOut")}
      </Button>
    </Screen>
  );
}
