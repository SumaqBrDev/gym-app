import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "../../test/renderWithProviders";
import { LoginForm } from "./LoginForm";

const clerk = vi.hoisted(() => ({
  signIn: {
    status: "needs_first_factor",
    password: vi.fn(),
    finalize: vi.fn(),
  },
  errors: { fields: {} as Record<string, unknown>, global: null },
}));

const signOut = vi.hoisted(() => vi.fn());
const clearFlag = vi.hoisted(() => vi.fn());
vi.mock("./useSignOut", () => ({ useSignOut: () => signOut, clearSignOutReloadFlag: clearFlag }));

vi.mock("@clerk/react", () => ({
  useSignIn: () => ({ signIn: clerk.signIn, errors: clerk.errors, fetchStatus: "idle" }),
}));

async function fillAndSubmit(gymCode: string, username: string, password: string) {
  const user = userEvent.setup();
  await user.type(screen.getByLabelText("Gym code"), gymCode);
  await user.type(screen.getByLabelText("Username"), username);
  await user.type(screen.getByLabelText("Password"), password);
  await user.click(screen.getByRole("button", { name: "Sign in" }));
}

beforeEach(() => {
  signOut.mockReset().mockResolvedValue(true);
  clearFlag.mockReset();
  clerk.signIn.status = "needs_first_factor";
  clerk.signIn.password.mockReset().mockImplementation(async () => {
    clerk.signIn.status = "complete";
    return { error: null };
  });
  clerk.signIn.finalize.mockReset().mockResolvedValue({ error: null });
  clerk.errors.fields = {};
});

describe("LoginForm", () => {
  it("clears the stale sign-out reload marker when the login screen mounts", async () => {
    await renderWithProviders(<LoginForm />);

    expect(clearFlag).toHaveBeenCalledTimes(1);
  });

  it("clears the marker again after a successful sign-in", async () => {
    await renderWithProviders(<LoginForm />);
    clearFlag.mockClear();

    await fillAndSubmit("acme", "ana", "pw-123456");

    await waitFor(() => expect(clearFlag).toHaveBeenCalledTimes(1));
  });

  it("exposes labelled fields with the right autocomplete hints", async () => {
    await renderWithProviders(<LoginForm />);

    expect(screen.getByLabelText("Gym code")).toHaveAttribute("autocomplete", "organization");
    expect(screen.getByLabelText("Username")).toHaveAttribute("autocomplete", "username");
    expect(screen.getByLabelText("Password")).toHaveAttribute("autocomplete", "current-password");
    expect(screen.getByLabelText("Password")).toHaveAttribute("type", "password");
  });

  it("signs in with the composed identifier and finalizes the session", async () => {
    await renderWithProviders(<LoginForm />);

    await fillAndSubmit(" FitCentral ", "Ana", "s3cret-pass");

    await waitFor(() => expect(clerk.signIn.finalize).toHaveBeenCalledTimes(1));
    expect(clerk.signIn.password).toHaveBeenCalledWith({ identifier: "fitcentral_ana", password: "s3cret-pass" });
  });

  it("signs the superadmin in with the reserved platform code", async () => {
    await renderWithProviders(<LoginForm />);

    await fillAndSubmit("platform", "root", "s3cret-pass");

    await waitFor(() => expect(clerk.signIn.password).toHaveBeenCalledWith({ identifier: "platform_root", password: "s3cret-pass" }));
  });

  it("shows one generic message that does not reveal which field was wrong", async () => {
    clerk.signIn.password.mockResolvedValue({ error: { code: "form_identifier_not_found", message: "Couldn't find your account." } });
    await renderWithProviders(<LoginForm />);

    await fillAndSubmit("nogym", "ana", "whatever1");

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("Invalid gym code, username or password.");
    expect(alert).not.toHaveTextContent(/find your account/i);
    expect(clerk.signIn.finalize).not.toHaveBeenCalled();
  });

  it("shows a rate-limit message on too many attempts", async () => {
    clerk.signIn.password.mockResolvedValue({ error: { code: "too_many_requests", message: "slow down" } });
    await renderWithProviders(<LoginForm />);

    await fillAndSubmit("fitcentral", "ana", "whatever1");

    expect(await screen.findByRole("alert")).toHaveTextContent("Too many attempts");
  });

  it.each(["needs_second_factor", "needs_client_trust"])("tells the user to contact the admin on %s", async (status) => {
    clerk.signIn.password.mockImplementation(async () => {
      clerk.signIn.status = status;
      return { error: null };
    });
    await renderWithProviders(<LoginForm />);

    await fillAndSubmit("fitcentral", "ana", "whatever1");

    expect(await screen.findByRole("alert")).toHaveTextContent("Contact your gym administrator");
    expect(clerk.signIn.finalize).not.toHaveBeenCalled();
  });

  it("treats a session with a pending task as unsupported", async () => {
    clerk.signIn.finalize.mockImplementation(async ({ navigate }: { navigate: (args: unknown) => void }) => {
      navigate({ session: { currentTask: { key: "setup-mfa" } }, decorateUrl: (url: string) => url });
      return { error: null };
    });
    await renderWithProviders(<LoginForm />);

    await fillAndSubmit("fitcentral", "ana", "whatever1");

    expect(await screen.findByRole("alert")).toHaveTextContent("Contact your gym administrator");
  });

  it("ends the half-open session when a pending task blocks the sign-in so a retry does not hit session exists", async () => {
    clerk.signIn.finalize.mockImplementation(async ({ navigate }: { navigate: (args: unknown) => void }) => {
      navigate({ session: { currentTask: { key: "setup-mfa" } }, decorateUrl: (url: string) => url });
      return { error: null };
    });
    await renderWithProviders(<LoginForm />);

    await fillAndSubmit("fitcentral", "ana", "whatever1");

    await waitFor(() => expect(signOut).toHaveBeenCalledTimes(1));
  });

  it("clears the password after a failed attempt", async () => {
    clerk.signIn.password.mockResolvedValue({ error: { code: "form_password_incorrect" } });
    await renderWithProviders(<LoginForm />);

    await fillAndSubmit("fitcentral", "ana", "wrong-pass");

    await screen.findByRole("alert");
    expect(screen.getByLabelText("Password")).toHaveValue("");
    expect(screen.getByLabelText("Username")).toHaveValue("ana");
  });

  it("hides the failure message as soon as the user edits a field", async () => {
    clerk.signIn.password.mockResolvedValue({ error: { code: "form_password_incorrect" } });
    await renderWithProviders(<LoginForm />);
    await fillAndSubmit("fitcentral", "ana", "wrong-pass");
    await screen.findByRole("alert");

    await userEvent.setup().type(screen.getByLabelText("Password"), "x");

    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it("shows the password-changed notice when asked", async () => {
    await renderWithProviders(<LoginForm notice="passwordChanged" />);

    expect(screen.getByRole("status")).toHaveTextContent("Your password was changed");
  });
});
