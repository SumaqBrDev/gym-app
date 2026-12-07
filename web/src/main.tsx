import { QueryClientProvider } from "@tanstack/react-query";
import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { I18nextProvider } from "react-i18next";
import { BrowserRouter } from "react-router";
import { App } from "./App";
import { AuthProvider } from "./features/auth/AuthProvider";
import { createQueryClient } from "./shared/api/queryClient";
import { createI18n, resolveLanguage } from "./i18n";
import "./styles.css";

const queryClient = createQueryClient();
const i18n = await createI18n(resolveLanguage(navigator.languages));
document.documentElement.lang = i18n.language;

const root = document.getElementById("root");
if (!root) throw new Error("Root element #root not found");

createRoot(root).render(
  <StrictMode>
    <AuthProvider>
      <QueryClientProvider client={queryClient}>
        <I18nextProvider i18n={i18n}>
          <BrowserRouter>
            <App />
          </BrowserRouter>
        </I18nextProvider>
      </QueryClientProvider>
    </AuthProvider>
  </StrictMode>,
);
