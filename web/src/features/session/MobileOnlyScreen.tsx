import { useTranslation } from "react-i18next";
import { Button } from "../../shared/ui/Button";
import { Screen } from "../../shared/ui/Screen";
import { useSignOut } from "../auth/useSignOut";

/** Trainers and members have no web panel: they are pointed to the mobile app. */
export function MobileOnlyScreen() {
  const { t } = useTranslation();
  const signOut = useSignOut();

  return (
    <Screen title={t("session.mobileOnly.title")}>
      <p className="text-body-md text-light-on-surface-variant">{t("session.mobileOnly.body")}</p>
      <Button variant="secondary" onClick={() => void signOut()}>
        {t("common.signOut")}
      </Button>
    </Screen>
  );
}
