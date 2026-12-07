import { useTranslation } from "react-i18next";
import { useSignOut } from "../auth/useSignOut";
import { Button } from "../../shared/ui/Button";
import { Screen } from "../../shared/ui/Screen";

export type BlockedCode = "GYM_INACTIVE" | "GYM_EXPIRED" | "USER_DISABLED";

/** Shown when the backend refuses the account because of its gym or user state. */
export function BlockedScreen({ code }: Readonly<{ code: BlockedCode }>) {
  const { t } = useTranslation();
  const signOut = useSignOut();

  return (
    <Screen title={t(`session.blocked.${code}.title`)}>
      <p className="text-body-md text-light-on-surface-variant">{t(`session.blocked.${code}.body`)}</p>
      <Button variant="secondary" onClick={() => void signOut()}>
        {t("common.signOut")}
      </Button>
    </Screen>
  );
}
