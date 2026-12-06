import { useTranslation } from "react-i18next";

/** Application shell; role-based route trees and login arrive in the next slices. */
export function App() {
  const { t } = useTranslation();

  return (
    <main className="mx-auto flex min-h-screen max-w-md flex-col justify-center gap-gutter-sm px-page-margin">
      <h1 className="font-headline text-headline-lg text-light-primary">{t("app.name")}</h1>
      <p className="text-body-md text-light-on-surface-variant">{t("app.tagline")}</p>
    </main>
  );
}
