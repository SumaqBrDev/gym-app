import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import type { ManagedUserDetail } from "../../../shared/api/generated/model";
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
  vi.setSystemTime(new Date(2026, 0, 31, 12));
});
afterEach(() => {
  vi.useRealTimers();
  server.resetHandlers();
});

const user = { id: "m1", username: "bea", displayName: "Bea Diaz", role: "MEMBER", status: "AWAITING_APPROVAL", mustChangePassword: false } as ManagedUserDetail;
const problem = (status: number, code: string) =>
  HttpResponse.json({ type: "about:blank", title: "x", status, code }, { status, headers: { "Content-Type": "application/problem+json" } });

const open = async () => {
  const view = await renderWithProviders(<ApproveRegistrationButton user={user} onConflict={onConflict} />);
  const typer = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
  await typer.click(screen.getByRole("button", { name: "Approve" }));
  return { ...view, typer };
};
const onConflict = vi.fn();
beforeEach(() => onConflict.mockReset());

describe("ApproveRegistrationButton", () => {
  it("opens a labelled dialog with the membership date prefilled one month ahead", async () => {
    await open();

    expect(screen.getByRole("dialog", { name: "Approve registration" })).toBeInTheDocument();
    expect(screen.getByLabelText("Membership valid until")).toHaveValue("2026-02-28");
    expect(screen.getByLabelText("Membership valid until")).toHaveFocus();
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
  });

  it("requires a valid date and does not call the API without one", async () => {
    const { typer } = await open();

    await typer.clear(screen.getByLabelText("Membership valid until"));
    await typer.click(screen.getByRole("button", { name: "Approve registration" }));

    expect(await screen.findByText("Enter a date between 2000-01-01 and 2100-12-31.")).toBeInTheDocument();
    expect(screen.getByRole("dialog")).toBeInTheDocument();
  });

  it("reports a conflict to the page, closes and refreshes when the request was handled elsewhere", async () => {
    server.use(http.post(`${BASE}/users/m1\\:approve`, () => problem(409, "CONFLICT")));
    const { typer } = await open();

    await typer.click(screen.getByRole("button", { name: "Approve registration" }));

    await waitFor(() => expect(onConflict).toHaveBeenCalledTimes(1));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("keeps the dialog open with a translated error on another failure, and Cancel closes it", async () => {
    server.use(http.post(`${BASE}/users/m1\\:approve`, () => problem(403, "FORBIDDEN")));
    const { typer } = await open();

    await typer.click(screen.getByRole("button", { name: "Approve registration" }));

    expect(await screen.findByRole("alert")).toBeInTheDocument();
    expect(onConflict).not.toHaveBeenCalled();
    await typer.click(screen.getByRole("button", { name: "Cancel" }));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });
});
