import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { configureApi } from "../../shared/api/mutator";
import { renderWithProviders } from "../../test/renderWithProviders";
import { ChangePasswordScreen } from "./ChangePasswordScreen";

const BASE = "http://api.test";
const signOut = vi.hoisted(() => vi.fn());

vi.mock("../auth/useSignOut", () => ({ useSignOut: () => signOut }));

const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => {
  configureApi({ baseUrl: BASE, getToken: async () => "tok" });
  signOut.mockResolvedValue(true);
});
afterEach(() => {
  server.resetHandlers();
  signOut.mockReset();
});

async function submit(current: string, next: string) {
  const user = userEvent.setup();
  await user.type(screen.getByLabelText("Current password"), current);
  await user.type(screen.getByLabelText("New password"), next);
  await user.click(screen.getByRole("button", { name: "Change password" }));
}

function rejectWith(status: number, code: string) {
  server.use(
    http.post(`${BASE}/me/password`, () =>
      HttpResponse.json(
        { type: "about:blank", title: "x", status, code, detail: "backend detail" },
        { status, headers: { "Content-Type": "application/problem+json" } },
      ),
    ),
  );
}

describe("ChangePasswordScreen", () => {
  it("uses the right autocomplete hints", async () => {
    await renderWithProviders(<ChangePasswordScreen />);

    expect(screen.getByLabelText("Current password")).toHaveAttribute("autocomplete", "current-password");
    expect(screen.getByLabelText("New password")).toHaveAttribute("autocomplete", "new-password");
  });

  it("posts both passwords then signs out so the user signs in again", async () => {
    let body: unknown;
    server.use(
      http.post(`${BASE}/me/password`, async ({ request }) => {
        body = await request.json();
        return new HttpResponse(null, { status: 204 });
      }),
    );
    await renderWithProviders(<ChangePasswordScreen />);

    await submit("old-pass-1", "new-pass-123");

    await waitFor(() => expect(signOut).toHaveBeenCalledWith("/?notice=password-changed"));
    expect(body).toEqual({ currentPassword: "old-pass-1", newPassword: "new-pass-123" });
  });

  it("lets the user sign out instead of changing the password", async () => {
    await renderWithProviders(<ChangePasswordScreen />);

    await userEvent.setup().click(screen.getByRole("button", { name: "Sign out" }));

    expect(signOut).toHaveBeenCalledTimes(1);
  });

  it("signs out when the session is no longer valid (401), like the session gate", async () => {
    rejectWith(401, "UNAUTHENTICATED");
    await renderWithProviders(<ChangePasswordScreen />);

    await submit("old-pass-1", "new-pass-123");

    await waitFor(() => expect(signOut).toHaveBeenCalledTimes(1));
  });

  it("shows an error with a retry when sign-out fails after a successful change", async () => {
    server.use(http.post(`${BASE}/me/password`, () => new HttpResponse(null, { status: 204 })));
    signOut.mockResolvedValueOnce(false);
    await renderWithProviders(<ChangePasswordScreen />);

    await submit("old-pass-1", "new-pass-123");

    expect(await screen.findByRole("alert")).toHaveTextContent("could not sign you out");
    await userEvent.setup().click(screen.getByRole("button", { name: "Try again" }));
    expect(signOut).toHaveBeenCalledTimes(2);
    expect(signOut).toHaveBeenLastCalledWith("/?notice=password-changed");
    await waitFor(() => expect(screen.queryByRole("alert")).not.toBeInTheDocument());
  });

  it("shows an error with a retry when sign-out fails after a 401", async () => {
    rejectWith(401, "UNAUTHENTICATED");
    signOut.mockResolvedValueOnce(false);
    await renderWithProviders(<ChangePasswordScreen />);

    await submit("old-pass-1", "new-pass-123");

    expect(await screen.findByRole("alert")).toHaveTextContent("could not sign you out");
    expect(screen.getByRole("button", { name: "Try again" })).toBeInTheDocument();
  });

  it("clears both password fields after a rejected attempt", async () => {
    rejectWith(422, "CURRENT_PASSWORD_INVALID");
    await renderWithProviders(<ChangePasswordScreen />);

    await submit("wrong-pass", "new-pass-123");

    await screen.findByRole("alert");
    expect(screen.getByLabelText("Current password")).toHaveValue("");
    expect(screen.getByLabelText("New password")).toHaveValue("");
  });

  it("flags the new password field as invalid and links its error", async () => {
    await renderWithProviders(<ChangePasswordScreen />);

    await submit("old-pass-1", "short");

    const field = screen.getByLabelText("New password");
    expect(field).toHaveAttribute("aria-invalid", "true");
    expect(field).toHaveAccessibleDescription(/at least 8 characters/);
  });

  it("rejects a short new password without calling the API", async () => {
    await renderWithProviders(<ChangePasswordScreen />);

    await submit("old-pass-1", "short");

    expect(await screen.findByRole("alert")).toHaveTextContent("at least 8 characters");
    expect(signOut).not.toHaveBeenCalled();
  });

  it("shows a translated message when the current password is wrong", async () => {
    rejectWith(422, "CURRENT_PASSWORD_INVALID");
    await renderWithProviders(<ChangePasswordScreen />);

    await submit("wrong-pass", "new-pass-123");

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("The current password is not correct.");
    expect(alert).not.toHaveTextContent("backend detail");
    expect(signOut).not.toHaveBeenCalled();
  });

  it("shows a translated message when the new password is rejected", async () => {
    rejectWith(422, "PASSWORD_REJECTED");
    await renderWithProviders(<ChangePasswordScreen />);

    await submit("old-pass-1", "password123");

    expect(await screen.findByRole("alert")).toHaveTextContent("This password is not accepted");
  });

  it("tells the user to wait when there were too many attempts", async () => {
    rejectWith(429, "TOO_MANY_PASSWORD_ATTEMPTS");
    await renderWithProviders(<ChangePasswordScreen />);

    await submit("old-pass-1", "new-pass-123");

    expect(await screen.findByRole("alert")).toHaveTextContent("Too many attempts. Wait a few minutes");
    expect(signOut).not.toHaveBeenCalled();
  });

  it("falls back to the generic error text for other codes", async () => {
    rejectWith(409, "CONFLICT");
    await renderWithProviders(<ChangePasswordScreen />);

    await submit("old-pass-1", "new-pass-123");

    expect(await screen.findByRole("alert")).toHaveTextContent("conflicts with the current state");
  });
});
