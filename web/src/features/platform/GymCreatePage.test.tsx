import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { Route, Routes } from "react-router";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { configureApi } from "../../shared/api/mutator";
import { renderWithProviders } from "../../test/renderWithProviders";
import { GymCreatePage } from "./GymCreatePage";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

const created = { id: "g9", code: "fitcentral", name: "Fit Central", language: "pt-BR", timezone: "America/Sao_Paulo", status: "ACTIVE", validUntil: "2027-01-31", logoMediaId: null };

async function renderCreate() {
  return renderWithProviders(
    <Routes>
      <Route path="/platform/gyms/new" element={<GymCreatePage />} />
      <Route path="/platform/gyms" element={<p>gym list page</p>} />
    </Routes>,
    { route: "/platform/gyms/new" },
  );
}

async function fill(code: string) {
  const user = userEvent.setup();
  await user.type(screen.getByLabelText("Gym code"), code);
  await user.type(screen.getByLabelText("Name"), "Fit Central");
  await user.selectOptions(screen.getByLabelText("Language"), "pt-BR");
  await user.selectOptions(screen.getByLabelText("Time zone"), "America/Sao_Paulo");
  await user.type(screen.getByLabelText("Valid until"), "2027-01-31");
  await user.click(screen.getByRole("button", { name: "Create gym" }));
}

function reject(status: number, code: string) {
  server.use(http.post(`${BASE}/platform/gyms`, () => HttpResponse.json({ type: "about:blank", title: "x", status, code, detail: "backend detail" }, { status, headers: { "Content-Type": "application/problem+json" } })));
}

describe("GymCreatePage", () => {
  it("offers the three languages and the IANA time zones", async () => {
    await renderCreate();

    const languages = screen.getByLabelText("Language");
    expect(Array.from(languages.querySelectorAll("option")).map((o) => o.value)).toEqual(["es", "en", "pt-BR"]);
    expect(screen.getByRole("option", { name: "America/Lima" })).toBeInTheDocument();
  });

  it("posts the normalized gym and goes back to the list", async () => {
    let body: unknown;
    server.use(http.post(`${BASE}/platform/gyms`, async ({ request }) => { body = await request.json(); return HttpResponse.json(created, { status: 201 }); }));
    await renderCreate();

    await fill("  FitCentral ");

    expect(await screen.findByText("gym list page")).toBeInTheDocument();
    expect(body).toEqual({ code: "fitcentral", name: "Fit Central", language: "pt-BR", timezone: "America/Sao_Paulo", validUntil: "2027-01-31" });
  });

  it.each([
    ["fit_central", "Use 3 to 20 lowercase letters or digits."],
    ["platform", "This code is reserved."],
  ])("blocks the code %s without calling the API", async (code, message) => {
    await renderCreate();

    await fill(code);

    const field = screen.getByLabelText("Gym code");
    expect(field).toHaveAttribute("aria-invalid", "true");
    expect(field).toHaveAccessibleDescription(expect.stringContaining(message));
  });

  it("shows GYM_CODE_TAKEN under the code field", async () => {
    reject(409, "GYM_CODE_TAKEN");
    await renderCreate();

    await fill("fitcentral");

    const field = screen.getByLabelText("Gym code");
    await waitFor(() => expect(field).toHaveAttribute("aria-invalid", "true"));
    expect(field).toHaveAccessibleDescription(expect.stringContaining("already in use"));
    expect(screen.queryByText("backend detail")).not.toBeInTheDocument();
  });

  it("shows VALIDATION_FAILED as a form error", async () => {
    reject(400, "VALIDATION_FAILED");
    await renderCreate();

    await fill("fitcentral");

    expect(await screen.findByRole("alert")).toHaveTextContent("Some of the data you entered is not valid.");
    expect(screen.getByLabelText("Gym code")).not.toHaveAttribute("aria-invalid");
  });

  it("falls back to the generic message for unknown codes", async () => {
    reject(500, "SOMETHING_NEW");
    await renderCreate();

    await fill("fitcentral");

    expect(await screen.findByRole("alert")).toHaveTextContent("Something went wrong");
  });
});
