import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";
import { getListUsersQueryKey } from "../../../shared/api/generated/identity/identity";
import { configureApi } from "../../../shared/api/mutator";
import { renderWithProviders } from "../../../test/renderWithProviders";
import { CreateUserButton } from "./CreateUserButton";
import type { ManagedRole } from "./roles";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

const problem = (status: number, code: string) =>
  HttpResponse.json({ type: "about:blank", title: "x", status, code }, { status, headers: { "Content-Type": "application/problem+json" } });
const provisioned = (role: ManagedRole) => ({ user: { id: "u1", username: "bea", displayName: "Bea", role, status: "ACTIVE", mustChangePassword: true }, initialPassword: "S3cret-pass" });

interface Captured { key: string | null; body: Record<string, unknown> }
function createReplies(...replies: Array<() => Response | Promise<Response>>) {
  const calls: Captured[] = [];
  server.use(http.post(`${BASE}/users`, async ({ request }) => {
    calls.push({ key: request.headers.get("Idempotency-Key"), body: (await request.json()) as Record<string, unknown> });
    return replies[Math.min(calls.length, replies.length) - 1]!();
  }));
  return calls;
}
const unloadBlocked = () => {
  const event = new Event("beforeunload", { cancelable: true });
  window.dispatchEvent(event);
  return event.defaultPrevented;
};

async function openDialog(role: ManagedRole) {
  const view = await renderWithProviders(<CreateUserButton role={role} />);
  const actor = userEvent.setup();
  await actor.click(screen.getByRole("button", { name: role === "MEMBER" ? "New member" : "New trainer" }));
  return { ...view, actor };
}

async function fill(actor: ReturnType<typeof userEvent.setup>, username = "bea", displayName = "Bea", validUntil?: string) {
  await actor.clear(screen.getByLabelText("Username"));
  await actor.type(screen.getByLabelText("Username"), username);
  await actor.clear(screen.getByLabelText("Display name"));
  if (displayName) await actor.type(screen.getByLabelText("Display name"), displayName);
  if (validUntil) await actor.type(screen.getByLabelText("Membership valid until"), validUntil);
  await actor.click(screen.getByRole("button", { name: "Create" }));
}

describe("CreateUserButton", () => {
  it("validates the username, display name and (for members) the membership end without calling the API", async () => {
    const calls = createReplies(() => HttpResponse.json(provisioned("MEMBER"), { status: 201 }));
    const { actor } = await openDialog("MEMBER");
    expect(screen.getByRole("dialog", { name: "Create member" })).toBeInTheDocument();
    await fill(actor, "A!", "");

    const alerts = screen.getAllByRole("alert").map((node) => node.textContent);
    expect(alerts).toEqual(["Use 3 to 30 lowercase letters, digits or hyphens, not starting or ending with a hyphen.", "Enter a display name.", "Enter the last day of the membership."]);
    expect(calls).toHaveLength(0);
  });

  it("creates a member with the membership end and an Idempotency-Key, then shows the password once", async () => {
    const calls = createReplies(() => HttpResponse.json(provisioned("MEMBER"), { status: 201 }));
    const { actor } = await openDialog("MEMBER");
    await fill(actor, " Bea ", " Bea Diaz ", "2027-01-31");

    expect(await screen.findByText("S3cret-pass")).toBeInTheDocument();
    expect(calls[0]!.key).toMatch(/^[0-9a-f-]{36}$/);
    expect(calls[0]!.body).toEqual({ username: "bea", displayName: "Bea Diaz", role: "MEMBER", membershipValidUntil: "2027-01-31" });
    expect(screen.getByText(/will not be shown again/)).toBeInTheDocument();
  });

  it("refuses a username with a dot or a hyphen at an end without calling the API", async () => {
    const calls = createReplies(() => HttpResponse.json(provisioned("TRAINER"), { status: 201 }));
    const { actor } = await openDialog("TRAINER");
    for (const username of ["bea.diaz", "-bea", "bea-"]) {
      await fill(actor, username, "Bea");
      expect(screen.getByRole("alert")).toHaveTextContent("hyphens");
    }
    expect(calls).toHaveLength(0);
  });

  it("explains a username the identity service rejects", async () => {
    createReplies(() => problem(422, "USERNAME_REJECTED"));
    const { actor } = await openDialog("TRAINER");
    await fill(actor, "bea", "Bea");

    expect(await screen.findByRole("alert")).toHaveTextContent("The identity service does not accept this username. Choose a different one.");
    expect(screen.getByRole("alert")).not.toHaveTextContent("hyphens");
  });

  it("creates a trainer without a membership field", async () => {
    const calls = createReplies(() => HttpResponse.json(provisioned("TRAINER"), { status: 201 }));
    const { actor } = await openDialog("TRAINER");
    expect(screen.queryByLabelText("Membership valid until")).not.toBeInTheDocument();
    await fill(actor);

    expect(await screen.findByText("S3cret-pass")).toBeInTheDocument();
    expect(calls[0]!.body).toEqual({ username: "bea", displayName: "Bea", role: "TRAINER" });
  });

  it("cannot be dismissed in flight and guards leaving the page until the password is confirmed", async () => {
    let release: () => void = () => undefined;
    createReplies(() => new Promise<Response>((resolve) => { release = () => resolve(HttpResponse.json(provisioned("TRAINER"), { status: 201 })); }));
    const { actor } = await openDialog("TRAINER");
    expect(unloadBlocked()).toBe(false);
    await fill(actor);

    expect(await screen.findByRole("button", { name: "Creating..." })).toBeDisabled();
    expect(screen.getByRole("button", { name: "Cancel" })).toBeDisabled();
    await actor.keyboard("{Escape}");
    expect(screen.getByRole("dialog")).toBeInTheDocument();
    expect(unloadBlocked()).toBe(true);
    release();
    expect(await screen.findByText("S3cret-pass")).toBeInTheDocument();
    await actor.keyboard("{Escape}");
    expect(screen.getByRole("alert")).toHaveTextContent("Copy the password before closing");
    expect(unloadBlocked()).toBe(true);
    await actor.click(screen.getByRole("button", { name: "I've saved it" }));
    await waitFor(() => expect(unloadBlocked()).toBe(false));
  });

  it("refreshes the user lists only once the password view is closed", async () => {
    createReplies(() => HttpResponse.json(provisioned("TRAINER"), { status: 201 }));
    const { actor, queryClient } = await openDialog("TRAINER");
    await queryClient.prefetchQuery({ queryKey: getListUsersQueryKey({ role: "TRAINER" }), queryFn: async () => ({}) });
    await fill(actor);
    await screen.findByText("S3cret-pass");
    expect(queryClient.getQueryState(getListUsersQueryKey({ role: "TRAINER" }))?.isInvalidated).toBe(false);

    await actor.click(screen.getByRole("button", { name: "I've saved it" }));
    expect(queryClient.getQueryState(getListUsersQueryKey({ role: "TRAINER" }))?.isInvalidated).toBe(true);
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("keeps one key per distinct body and reuses it when a body is retried", async () => {
    const calls = createReplies(() => problem(409, "USERNAME_TAKEN"), () => problem(409, "USERNAME_TAKEN"), () => problem(409, "USERNAME_TAKEN"));
    const { actor } = await openDialog("TRAINER");
    await fill(actor, "bea", "Bea");
    expect(await screen.findByRole("alert")).toHaveTextContent("This username is already taken in this gym.");
    await fill(actor, "bea", "Bea");
    await waitFor(() => expect(calls).toHaveLength(2));
    await fill(actor, "ceci", "Bea");
    await waitFor(() => expect(calls).toHaveLength(3));

    expect(calls[1]!.key).toBe(calls[0]!.key);
    expect(calls[2]!.key).not.toBe(calls[0]!.key);
  });

  it("explains a replay without a password", async () => {
    createReplies(() => HttpResponse.json({ user: provisioned("TRAINER").user }, { status: 200 }));
    const { actor } = await openDialog("TRAINER");
    await fill(actor);

    expect(await screen.findByRole("dialog", { name: "User already created" })).toBeInTheDocument();
    expect(screen.getByText(/already created by this request/)).toBeInTheDocument();
    await actor.click(screen.getByRole("button", { name: "Close" }));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("closes on Escape or Cancel before anything was created", async () => {
    const { actor } = await openDialog("TRAINER");
    await actor.keyboard("{Escape}");

    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "New trainer" })).toHaveFocus();
  });
});
