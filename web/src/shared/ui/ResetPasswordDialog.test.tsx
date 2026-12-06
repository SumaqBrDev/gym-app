import { act, cleanup, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "../../test/renderWithProviders";
import { ResetPasswordDialog } from "./ResetPasswordDialog";

/** Fires `beforeunload` the way a browser does and reports whether the page asked to stay. */
function unloadIsBlocked(): boolean {
  const event = new Event("beforeunload", { cancelable: true });
  window.dispatchEvent(event);
  return event.defaultPrevented;
}

function setup() {
  let resolve: (value: { newPassword: string }) => void = () => undefined;
  const reset = vi.fn(() => new Promise<{ newPassword: string }>((done) => { resolve = done; }));
  const onClose = vi.fn();
  const onDone = vi.fn();
  const view = renderWithProviders(<ResetPasswordDialog username="ana" reset={reset} onClose={onClose} onDone={onDone} />);
  return { view, reset, onClose, onDone, finish: (password: string) => act(async () => resolve({ newPassword: password })) };
}

describe("ResetPasswordDialog", () => {
  // Unmounting an active guard asks the browser to step back; let that settle so it cannot leak into the next test.
  afterEach(async () => {
    cleanup();
    await waitFor(() => expect((window.history.state as { navGuard?: string } | null)?.navGuard).toBeUndefined());
    await new Promise((resolve) => setTimeout(resolve, 20));
  });

  it("blocks Escape, Cancel and leaving the page while the request is in flight", async () => {
    const { view, onClose } = setup();
    await view;
    const user = userEvent.setup();
    expect(unloadIsBlocked()).toBe(false);
    await user.click(screen.getByRole("button", { name: "Generate new password" }));

    expect(await screen.findByRole("button", { name: "Generating..." })).toBeDisabled();
    expect(screen.getByRole("button", { name: "Cancel" })).toBeDisabled();
    await user.keyboard("{Escape}");
    expect(onClose).not.toHaveBeenCalled();
    expect(unloadIsBlocked()).toBe(true);
  });

  it("keeps the leave-page guard while the one-time password is shown and confirming hands control back to the owner", async () => {
    const { view, finish, onDone } = setup();
    await view;
    const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: "Generate new password" }));
    await finish("S3cret-pass");

    expect(await screen.findByText("S3cret-pass")).toBeInTheDocument();
    expect(unloadIsBlocked()).toBe(true);
    await user.keyboard("{Escape}");
    expect(screen.getByRole("alert")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "I've saved it" }));
    expect(onDone).toHaveBeenCalledTimes(1);
  });

  it("absorbs browser Back while the one-time password is shown and tells the user to copy it", async () => {
    window.history.replaceState({ idx: 1 }, "", "/admin/members/m1");
    const { view, finish } = setup();
    await view;
    const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: "Generate new password" }));
    await finish("S3cret-pass");
    expect(await screen.findByText("S3cret-pass")).toBeInTheDocument();
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();

    window.history.back();

    expect(await screen.findByRole("alert")).toHaveTextContent("Copy the password before");
    expect(screen.getByText("S3cret-pass")).toBeInTheDocument();
    expect(window.location.pathname).toBe("/admin/members/m1");
  });
});
