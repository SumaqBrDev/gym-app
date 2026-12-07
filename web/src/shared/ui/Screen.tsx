import type { ReactNode } from "react";

interface ScreenProps {
  readonly title: string;
  readonly children?: ReactNode;
}

/** Full-page centered column used by status screens (blocked, mobile-only, forced password change). */
export function Screen({ title, children }: Readonly<ScreenProps>) {
  return (
    <main className="mx-auto flex min-h-screen max-w-md flex-col justify-center gap-gutter-md px-page-margin">
      <h1 className="font-headline text-headline-lg text-light-primary">{title}</h1>
      {children}
    </main>
  );
}
