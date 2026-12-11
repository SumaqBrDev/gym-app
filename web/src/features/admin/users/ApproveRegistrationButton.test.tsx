import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import type { ManagedUserDetail } from "../../../shared/api/generated/model";
import { getGetMeQueryKey } from "../../../shared/api/generated/identity/identity";
import { configureApi } from "../../../shared/api/mutator";
import { renderWithProviders } from "../../../test/renderWithProviders";
import { ApproveRegistrationButton } from "./ApproveRegistrationButton";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => {
  configureApi({ baseUrl: BASE, getToken: async () => "tok" });
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date("2026-01-31T12:00:00Z"));
  gymZone = "UTC";
});
afterEach(() => {
  vi.useRealTimers();
  server.resetHandlers();
});

const user = { id: "m1", username: "bea", displayName: "Bea Diaz", role: "MEMBER", status: "AWAITING_APPROVAL", mustChangePassword: false } as ManagedUserDetail;
const problem = (status: number, code: string) =>
  HttpResponse.json({ type: "about:blank", title: "x", status, code }, { status, headers: { "Content-Type": "application/problem+json" } });

let gymZone = "UTC";
const open = async () => {
  server.use(http.get(`${BASE}/me`, () => HttpResponse.json({ id: "u1", role: "GYM_ADMIN", locale: "en", gym: { code: "fit", name: "Fit", logoMediaId: null, timezone: gymZone } })));
  const view = await renderWithProviders(<ApproveRegistrationButton user={user} onOpen={onOpen} onResult={onResult} />);
  await waitFor(() => expect(view.queryClient.getQueryData(getGetMeQueryKey())).toBeDefined());
  const typer = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
  await typer.click(screen.getByRole("button", { name: "Approve" }));
  return { ...view, typer };
};
const onOpen = vi.fn();
const onResult = vi.fn();
beforeEach(() => {
  onOpen.mockReset();
  onResult.mockReset();
});

describe("ApproveRegistrationButton", () => {
  it("opens a labelled dialog with the membership date prefilled one month ahead", async () => {
    await open();

    expect(screen.getByRole("dialog", { name: "Approve registration" })).toBeInTheDocument();
    expect(screen.getByLabelText("Membership valid until")).toHaveValue("2026-02-28");
    expect(screen.getByLabelText("Membership valid until")).toHaveFocus();
  });

  it("prefills one month from today in the gym's calendar, not the browser's, across midnight", async () => {
    vi.setSystemTime(new Date("2026-03-01T02:00:00Z"));
    gymZone = "America/Lima";
    await open();

    expect(screen.getByLabelText("Membership valid until")).toHaveValue("2026-03-28");
    expect(onOpen).toHaveBeenCalledTimes(1);
  });

  it("sends the chosen date and refreshes the user", async () => {
    let body: unknown;
    server.use(http.post(`${BASE}/users/m1\\:approve`, async ({ request }) => {
      body = await request.json();
      return HttpResponse.json({ ...user, status: "ACTIVE" });
    }));
    const { typer } = await open();

    const input = screen.getByLabelText("Membership valid until");
    await typer.clear(input);
    await typer.type(input, "2026-12-31");
    await typer.click(screen.getByRole("button", { name: "Approve registration" }));

    await waitFor(() => expect(body).toEqual({ membershipValidUntil: "2026-12-31" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(onResult).toHaveBeenCalledWith("done");
  });

  it("requires a valid date and does not call the API without one", async () => {
    const { typer } = await open();

    await typer.clear(screen.getByLabelText("Membership valid until"));
    await typer.click(screen.getByRole("button", { name: "Approve registration" }));

    expect(await screen.findByText("Enter a date between 2000-01-01 and 2100-12-31.")).toBeInTheDocument();
    expect(screen.getByRole("dialog")).toBeInTheDocument();
  });

  it("closes and reports a conflict result when the request changed elsewhere", async () => {
    server.use(http.post(`${BASE}/users/m1\\:approve`, () => problem(409, "CONFLICT")));
    const { typer } = await open();

    await typer.click(screen.getByRole("button", { name: "Approve registration" }));

    await waitFor(() => expect(onResult).toHaveBeenCalledWith("conflict"));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("keeps the dialog open with a translated error on another failure, and Cancel closes it", async () => {
    server.use(http.post(`${BASE}/users/m1\\:approve`, () => problem(403, "FORBIDDEN")));
    const { typer } = await open();

    await typer.click(screen.getByRole("button", { name: "Approve registration" }));

    expect(await screen.findByRole("alert")).toBeInTheDocument();
    expect(onResult).not.toHaveBeenCalled();
    await typer.click(screen.getByRole("button", { name: "Cancel" }));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });
});
