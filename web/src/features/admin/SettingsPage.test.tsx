import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { getGetMeQueryKey } from "../../shared/api/generated/identity/identity";
import { configureApi } from "../../shared/api/mutator";
import { renderWithProviders } from "../../test/renderWithProviders";
import { SettingsPage } from "./SettingsPage";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

let current = { name: "Fit Central", locale: "en" };
let meCalls = 0;
beforeEach(() => {
  current = { name: "Fit Central", locale: "en" };
  meCalls = 0;
  server.use(
    http.get(`${BASE}/gym`, () => HttpResponse.json({ id: "g1", code: "fitcentral", name: "Fit Central", language: "en", timezone: "America/Lima", status: "ACTIVE", validUntil: "2027-01-01", logoMediaId: null, memberSelfRegistration: false })),
    http.get(`${BASE}/me`, () => {
      meCalls += 1;
      return HttpResponse.json({ id: "u1", role: "GYM_ADMIN", locale: current.locale, gym: { code: "fitcentral", name: current.name, logoMediaId: null, timezone: "America/Lima" } });
    }),
  );
});

function patchReplies(reply: () => Response) {
  const bodies: unknown[] = [];
  server.use(http.patch(`${BASE}/gym`, async ({ request }) => {
    bodies.push(await request.json());
    return reply();
  }));
  return bodies;
}

describe("SettingsPage", () => {
  it("shows the branding fields, the read-only platform fields and the logo section", async () => {
    await renderWithProviders(<SettingsPage />);

    expect(await screen.findByLabelText("Name")).toHaveValue("Fit Central");
    expect(screen.getByLabelText("Language")).toHaveValue("en");
    expect(screen.getByText("America/Lima")).toBeInTheDocument();
    expect(screen.getByLabelText("Choose a logo")).toBeInTheDocument();
    expect(await screen.findByRole("checkbox", { name: "Allow members to register with the gym code" })).not.toBeChecked();
    expect(screen.getByRole("button", { name: "Save changes" })).toBeDisabled();
  });

  it("rejects an empty name without calling the API", async () => {
    const bodies = patchReplies(() => HttpResponse.json({}));
    await renderWithProviders(<SettingsPage />);
    const actor = userEvent.setup();
    await actor.clear(await screen.findByLabelText("Name"));
    await actor.click(screen.getByRole("button", { name: "Save changes" }));

    expect(screen.getByRole("alert")).toHaveTextContent("Enter a name.");
    expect(bodies).toHaveLength(0);
  });

  it("sends only what changed and refreshes /me so the language follows the gym", async () => {
    const bodies = patchReplies(() => {
      current = { name: "Fit Central", locale: "es" };
      return HttpResponse.json({});
    });
    await renderWithProviders(<SettingsPage />);
    const actor = userEvent.setup();
    await actor.selectOptions(await screen.findByLabelText("Language"), "es");
    await actor.click(screen.getByRole("button", { name: "Save changes" }));

    expect(await screen.findByText("Changes saved.")).toBeInTheDocument();
    expect(bodies).toEqual([{ language: "es" }]);
    expect(meCalls).toBe(2);
    await waitFor(() => expect(screen.getByLabelText("Language")).toHaveValue("es"));
  });

  it("maps an API error code to a translated message", async () => {
    patchReplies(() => HttpResponse.json({ type: "about:blank", title: "x", status: 403, code: "FORBIDDEN" }, { status: 403, headers: { "Content-Type": "application/problem+json" } }));
    await renderWithProviders(<SettingsPage />);
    const actor = userEvent.setup();
    await actor.type(await screen.findByLabelText("Name"), " 2");
    await actor.click(screen.getByRole("button", { name: "Save changes" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("You do not have access to this resource.");
  });

  it("adopts a change made elsewhere silently while the form is untouched, even after an earlier save", async () => {
    patchReplies(() => {
      current = { name: "Fit Central 2", locale: "en" };
      return HttpResponse.json({});
    });
    const { queryClient } = await renderWithProviders(<SettingsPage />);
    const actor = userEvent.setup();
    await actor.type(await screen.findByLabelText("Name"), " 2");
    await actor.click(screen.getByRole("button", { name: "Save changes" }));
    expect(await screen.findByText("Changes saved.")).toBeInTheDocument();

    current = { name: "Renamed by Bea", locale: "en" };
    await queryClient.invalidateQueries({ queryKey: getGetMeQueryKey() });

    await waitFor(() => expect(screen.getByLabelText("Name")).toHaveValue("Renamed by Bea"));
    expect(screen.queryByText(/updated elsewhere/)).not.toBeInTheDocument();
  });

  it("keeps the edit in progress and offers a reload when the gym changed elsewhere meanwhile", async () => {
    const bodies = patchReplies(() => HttpResponse.json({}));
    const { queryClient } = await renderWithProviders(<SettingsPage />);
    const actor = userEvent.setup();
    await actor.type(await screen.findByLabelText("Name"), " mine");
    current = { name: "Renamed by Bea", locale: "en" };
    await queryClient.invalidateQueries({ queryKey: getGetMeQueryKey() });

    expect(await screen.findByText(/updated elsewhere/)).toBeInTheDocument();
    expect(screen.getByLabelText("Name")).toHaveValue("Fit Central mine");
    await actor.click(screen.getByRole("button", { name: "Reload" }));
    expect(screen.getByLabelText("Name")).toHaveValue("Renamed by Bea");
    expect(screen.queryByText(/updated elsewhere/)).not.toBeInTheDocument();
    expect(bodies).toHaveLength(0);
  });
});
