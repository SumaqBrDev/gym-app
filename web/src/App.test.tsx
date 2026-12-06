import { render, screen } from "@testing-library/react";
import { I18nextProvider } from "react-i18next";
import { describe, expect, it } from "vitest";
import { App } from "./App";
import { createI18n } from "./i18n";

describe("App", () => {
  it("renders the shell in the active language", async () => {
    const i18n = await createI18n("pt-BR");

    render(
      <I18nextProvider i18n={i18n}>
        <App />
      </I18nextProvider>,
    );

    expect(screen.getByRole("heading", { name: "Gym SaaS" })).toBeInTheDocument();
    expect(screen.getByText("Gestão de academias, tudo em um só lugar")).toBeInTheDocument();
  });
});
