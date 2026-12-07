import { fireEvent, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { useGetMe } from "../../shared/api/generated/identity/identity";
import { configureApi } from "../../shared/api/mutator";
import { renderWithProviders } from "../../test/renderWithProviders";
import { LogoSection } from "./LogoSection";

const BASE = "http://api.test";
const STORAGE = "https://storage.test/logo";
const CORS = { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Methods": "PUT", "Access-Control-Allow-Headers": "*" };
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

let logoUrl: string | null = null;
let meCalls = 0;
const patches: unknown[] = [];
beforeEach(() => {
  logoUrl = null;
  meCalls = 0;
  patches.length = 0;
  server.use(
    http.get(`${BASE}/me`, () => {
      meCalls += 1;
      return HttpResponse.json({ id: "u1", role: "GYM_ADMIN", locale: "en", gym: { code: "fit", name: "Fit Central", logoMediaId: logoUrl ? "m1" : null, logoUrl, timezone: "America/Lima" } });
    }),
    http.post(`${BASE}/media/uploads`, () => HttpResponse.json({ id: "m1", uploadUrl: STORAGE, expiresAt: "2030-01-01T00:00:00Z", headers: { "Content-Type": "image/png" } }, { status: 201 })),
    http.options(STORAGE, () => new HttpResponse(null, { status: 204, headers: CORS })),
    http.put(STORAGE, () => new HttpResponse(null, { status: 200, headers: CORS })),
    http.post(`${BASE}/media/uploads/m1:complete`, () => HttpResponse.json({ id: "m1", purpose: "GYM_LOGO", status: "READY", contentType: "image/png", sizeBytes: 3 })),
    http.patch(`${BASE}/gym`, async ({ request }) => {
      patches.push(await request.json());
      logoUrl = "https://cdn.test/logo.png?sig=2";
      return HttpResponse.json({});
    }),
  );
});

/** Feeds the section from /me like the settings page does. */
function Harness() {
  const { data } = useGetMe();
  return data?.gym ? <LogoSection name={data.gym.name} logoUrl={data.gym.logoUrl} /> : null;
}

const png = () => new File([new Uint8Array([1, 2, 3])], "logo.png", { type: "image/png" });

describe("LogoSection", () => {
  it("shows the current logo from /me, or says there is none", async () => {
    await renderWithProviders(<Harness />);
    expect(await screen.findByText("No logo yet.")).toBeInTheDocument();
  });

  it("uploads the chosen image, links it to the gym and refreshes /me to show the new logo", async () => {
    await renderWithProviders(<Harness />);
    await userEvent.setup().upload(await screen.findByLabelText("Choose a logo"), png());

    expect(await screen.findByRole("img", { name: "Fit Central logo" })).toHaveAttribute("src", "https://cdn.test/logo.png?sig=2");
    expect(patches).toEqual([{ logoMediaId: "m1" }]);
    expect(meCalls).toBe(2);
    expect(screen.getByRole("status")).toHaveTextContent("Logo updated.");
  });

  it("refuses a file the gym logo does not accept without any request", async () => {
    await renderWithProviders(<Harness />);
    const gif = new File([new Uint8Array([1])], "logo.gif", { type: "image/gif" });
    // `accept` is only a hint of the picker, so the test bypasses it.
    await userEvent.setup({ applyAccept: false }).upload(await screen.findByLabelText("Choose a logo"), gif);

    expect(await screen.findByRole("alert")).toHaveTextContent("This file type is not accepted here.");
    expect(patches).toHaveLength(0);
  });

  it("clears the previous result as soon as a new upload starts", async () => {
    await renderWithProviders(<Harness />);
    const user = userEvent.setup({ applyAccept: false });
    await user.upload(await screen.findByLabelText("Choose a logo"), png());
    expect(await screen.findByText("Logo updated.")).toBeInTheDocument();

    const gif = new File([new Uint8Array([1])], "logo.gif", { type: "image/gif" });
    await user.upload(screen.getByLabelText("Choose a logo"), gif);

    expect(await screen.findByRole("alert")).toHaveTextContent("This file type is not accepted here.");
    expect(screen.queryByText("Logo updated.")).not.toBeInTheDocument();
  });

  it("refreshes /me once when the signed logo URL no longer loads, without looping on the same URL", async () => {
    logoUrl = "https://cdn.test/logo.png?sig=1";
    await renderWithProviders(<Harness />);
    const img = await screen.findByRole("img", { name: "Fit Central logo" });
    expect(meCalls).toBe(1);

    fireEvent.error(img);
    await waitFor(() => expect(meCalls).toBe(2));
    // /me answered the very same URL: further failures must not trigger more requests.
    fireEvent.error(await screen.findByRole("img", { name: "Fit Central logo" }));
    fireEvent.error(screen.getByRole("img", { name: "Fit Central logo" }));
    await new Promise((resolve) => setTimeout(resolve, 100));
    expect(meCalls).toBe(2);
  });

  it("does not link the gym when the upload fails", async () => {
    server.use(http.post(`${BASE}/media/uploads`, () => HttpResponse.json({ type: "about:blank", title: "x", status: 429, code: "TOO_MANY_PENDING_UPLOADS" }, { status: 429, headers: { "Content-Type": "application/problem+json" } })));
    await renderWithProviders(<Harness />);
    await userEvent.setup().upload(await screen.findByLabelText("Choose a logo"), png());

    expect(await screen.findByRole("alert")).toHaveTextContent("too many unfinished uploads");
    await waitFor(() => expect(patches).toHaveLength(0));
  });
});
