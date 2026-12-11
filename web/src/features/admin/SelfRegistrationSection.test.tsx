import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { configureApi } from "../../shared/api/mutator";
import { renderWithProviders } from "../../test/renderWithProviders";
import { SelfRegistrationSection } from "./SelfRegistrationSection";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

const gym = (memberSelfRegistration: boolean) => ({
  id: "g1", code: "fitcentral", name: "Fit Central", language: "en", timezone: "UTC", status: "ACTIVE", validUntil: "2027-01-01", logoMediaId: null, memberSelfRegistration,
});

function serve(initial: boolean, patchReply?: () => Response) {
  let stored = initial;
  const bodies: unknown[] = [];
  server.use(
    http.get(`${BASE}/gym`, () => HttpResponse.json(gym(stored))),
    http.patch(`${BASE}/gym`, async ({ request }) => {
      const body = (await request.json()) as { memberSelfRegistration: boolean };
      bodies.push(body);
      if (patchReply) return patchReply();
      stored = body.memberSelfRegistration;
      return HttpResponse.json(gym(stored));
    }),
  );
  return bodies;
}

describe("SelfRegistrationSection", () => {
  it("shows the setting off by default and explains what it does", async () => {
    serve(false);
    await renderWithProviders(<SelfRegistrationSection />);

    expect(await screen.findByRole("checkbox", { name: "Allow members to register with the gym code" })).not.toBeChecked();
    expect(screen.getByText(/Registrations always wait for your approval/)).toBeInTheDocument();
  });

  it("turns the setting on and sends only that property", async () => {
    const bodies = serve(false);
    await renderWithProviders(<SelfRegistrationSection />);
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("checkbox", { name: "Allow members to register with the gym code" }));

    expect(await screen.findByText("Setting saved.")).toBeInTheDocument();
    expect(bodies).toEqual([{ memberSelfRegistration: true }]);
    expect(screen.getByRole("checkbox", { name: "Allow members to register with the gym code" })).toBeChecked();
  });

  it("turns the setting off", async () => {
    const bodies = serve(true);
    await renderWithProviders(<SelfRegistrationSection />);
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("checkbox", { name: "Allow members to register with the gym code" }));

    expect(await screen.findByText("Setting saved.")).toBeInTheDocument();
    expect(bodies).toEqual([{ memberSelfRegistration: false }]);
    expect(screen.getByRole("checkbox", { name: "Allow members to register with the gym code" })).not.toBeChecked();
  });

  it("keeps the previous value and shows a translated error when the save fails", async () => {
    serve(false, () => HttpResponse.json({ type: "about:blank", title: "x", status: 403, code: "FORBIDDEN" }, { status: 403, headers: { "Content-Type": "application/problem+json" } }));
    await renderWithProviders(<SelfRegistrationSection />);
    const actor = userEvent.setup();
    await actor.click(await screen.findByRole("checkbox", { name: "Allow members to register with the gym code" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("You do not have access to this resource.");
    expect(screen.getByRole("checkbox", { name: "Allow members to register with the gym code" })).not.toBeChecked();
  });

  it("shows an error and no switch when the setting cannot be loaded", async () => {
    server.use(http.get(`${BASE}/gym`, () => HttpResponse.json({ type: "about:blank", title: "x", status: 403, code: "FORBIDDEN" }, { status: 403, headers: { "Content-Type": "application/problem+json" } })));
    await renderWithProviders(<SelfRegistrationSection />);

    expect(await screen.findByRole("alert")).toHaveTextContent("You do not have access to this resource.");
    expect(screen.queryByRole("checkbox")).not.toBeInTheDocument();
  });
});
