import { useTranslation } from "react-i18next";
import { Button } from "../../shared/ui/Button";
import { Screen } from "../../shared/ui/Screen";
import { useSignOut } from "../auth/useSignOut";

/** Placeholder landing for `/platform`; the real pages arrive with the superadmin slices. */
export default function PlatformHome() {
  const { t } = useTranslation();
  const signOut = useSignOut();

  return (
    <Screen title={t("platform.title")}>
      <p className="text-body-md text-light-on-surface-variant">{t("platform.placeholder")}</p>
      <Button variant="secondary" onClick={() => void signOut()}>
        {t("common.signOut")}
      </Button>
    </Screen>
  );
}
