import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render } from "@testing-library/react";
import type { ReactElement } from "react";
import { I18nextProvider } from "react-i18next";
import { MemoryRouter } from "react-router";
import { createI18n, type Language } from "../i18n";

interface Options {
  language?: Language;
  route?: string;
}

/** Renders `ui` with i18n, TanStack Query (no retries) and a memory router. */
export async function renderWithProviders(ui: ReactElement, { language = "en", route = "/" }: Options = {}) {
  const i18n = await createI18n(language);
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  const wrap = (node: ReactElement) => (
    <I18nextProvider i18n={i18n}>
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={[route]}>{node}</MemoryRouter>
      </QueryClientProvider>
    </I18nextProvider>
  );
  const view = render(wrap(ui));
  /** Re-renders inside the same providers (same query client and i18n instance). */
  const rerenderUi = (node: ReactElement) => view.rerender(wrap(node));
  return { ...view, i18n, queryClient, rerenderUi };
}
