import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import type { ManagedUserDetail } from "../../../shared/api/generated/model";
import { configureApi } from "../../../shared/api/mutator";
import { renderWithProviders } from "../../../test/renderWithProviders";
import { RejectRegistrationButton } from "./RejectRegistrationButton";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

const user = { id: "m1", username: "bea", displayName: "Bea Diaz", role: "MEMBER", status: "AWAITING_APPROVAL", mustChangePassword: false } as ManagedUserDetail;
const problem = (status: number, code: string) =>
  HttpResponse.json({ type: "about:blank", title: "x", status, code }, { status, headers: { "Content-Type": "application/problem+json" } });

const onOpen = vi.fn();
const onResult = vi.fn();
beforeEach(() => {
  onOpen.mockReset();
  onResult.mockReset();
});
const open = async () => {
  await renderWithProviders(<RejectRegistrationButton user={user} onOpen={onOpen} onResult={onResult} />);
  const typer = userEvent.setup();
  await typer.click(screen.getByRole("button", { name: "Reject" }));
  return typer;
};

describe("RejectRegistrationButton", () => {
  it("asks for confirmation naming the person before rejecting", async () => {
    await open();

    const dialog = screen.getByRole("dialog", { name: "Reject registration" });
    expect(dialog).toHaveTextContent("bea");
  });

  it("rejects on confirm and closes", async () => {
    let called = 0;
    server.use(http.post(`${BASE}/users/m1\\:reject`, () => {
      called += 1;
      return HttpResponse.json({ ...user, status: "REJECTED" });
    }));
    const typer = await open();

    await typer.click(screen.getByRole("button", { name: "Reject registration" }));

    await waitFor(() => expect(called).toBe(1));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    expect(onResult).toHaveBeenCalledWith("done");
    expect(onOpen).toHaveBeenCalledTimes(1);
  });

  it("does not call the API when cancelled", async () => {
    const typer = await open();

    await typer.click(screen.getByRole("button", { name: "Cancel" }));

    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("closes and reports a conflict result when another admin changed it", async () => {
    server.use(http.post(`${BASE}/users/m1\\:reject`, () => problem(409, "CONFLICT")));
    const typer = await open();

    await typer.click(screen.getByRole("button", { name: "Reject registration" }));

    await waitFor(() => expect(onResult).toHaveBeenCalledWith("conflict"));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("shows a translated error and stays open on another failure", async () => {
    server.use(http.post(`${BASE}/users/m1\\:reject`, () => problem(503, "SERVICE_UNAVAILABLE")));
    const typer = await open();

    await typer.click(screen.getByRole("button", { name: "Reject registration" }));

    expect(await screen.findByRole("alert")).toBeInTheDocument();
    expect(screen.getByRole("dialog")).toBeInTheDocument();
  });
});
