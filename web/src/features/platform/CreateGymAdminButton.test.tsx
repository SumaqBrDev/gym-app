import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { setupServer } from "msw/node";
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { getGetGymQueryKey, getGetPlatformDashboardQueryKey, getListGymsQueryKey } from "../../shared/api/generated/platform/platform";
import { configureApi } from "../../shared/api/mutator";
import { renderWithProviders } from "../../test/renderWithProviders";
import { CreateGymAdminButton } from "./CreateGymAdminButton";

const BASE = "http://api.test";
const server = setupServer();
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterAll(() => server.close());
beforeEach(() => configureApi({ baseUrl: BASE, getToken: async () => "tok" }));
afterEach(() => server.resetHandlers());

const user = { id: "u1", username: "ana", displayName: "Ana", role: "GYM_ADMIN", status: "ACTIVE", mustChangePassword: true };
const problem = (status: number, code: string) =>
  HttpResponse.json({ type: "about:blank", title: "x", status, code }, { status, headers: { "Content-Type": "application/problem+json" } });

interface Captured { key: string | null; body: unknown }
function createReplies(...replies: Array<() => Response | Promise<Response>>) {
  const calls: Captured[] = [];
  server.use(
    http.post(`${BASE}/platform/gyms/g1/admins`, async ({ request }) => {
      calls.push({ key: request.headers.get("Idempotency-Key"), body: await request.json() });
      const reply = replies[Math.min(calls.length, replies.length) - 1]!;
      return reply();
    }),
  );
  return calls;
}
const created = () => HttpResponse.json({ user, initialPassword: "S3cret-pass" }, { status: 201 });

async function openDialog() {
  const view = await renderWithProviders(<CreateGymAdminButton gym={{ id: "g1", name: "Fit Central" }} />);
  const actor = userEvent.setup();
  await actor.click(screen.getByRole("button", { name: "Create admin for Fit Central" }));
  return { ...view, actor };
}

async function submit(actor: ReturnType<typeof userEvent.setup>, username = "ana", displayName = "Ana") {
  await actor.clear(screen.getByLabelText("Username"));
  await actor.type(screen.getByLabelText("Username"), username);
  await actor.clear(screen.getByLabelText("Display name"));
  await actor.type(screen.getByLabelText("Display name"), displayName);
  await actor.click(screen.getByRole("button", { name: "Create admin" }));
}

describe("CreateGymAdminButton", () => {
  it("opens a labelled dialog and validates the username without calling the API", async () => {
    const calls = createReplies(created);
    const { actor } = await openDialog();

    expect(screen.getByRole("dialog", { name: "Create gym admin" })).toBeInTheDocument();
    await submit(actor, "A!", "Ana");

    expect(screen.getByRole("alert")).toHaveTextContent("Use 3 to 30 lowercase letters, digits or hyphens, not starting or ending with a hyphen.");
    expect(calls).toHaveLength(0);
  });

  it("sends an Idempotency-Key and shows the password once with a one-time warning", async () => {
    const calls = createReplies(created);
    const { actor } = await openDialog();
    await submit(actor);

    expect(await screen.findByText("S3cret-pass")).toBeInTheDocument();
    expect(calls[0]!.key).toMatch(/^[0-9a-f-]{36}$/);
    expect(calls[0]!.body).toEqual({ username: "ana", displayName: "Ana" });
    expect(screen.getByText(/will not be shown again/)).toBeInTheDocument();
  });

  it("copies the password and reports a clipboard failure with a manual fallback", async () => {
    createReplies(created);
    const { actor } = await openDialog();
    const write = vi.spyOn(navigator.clipboard, "writeText").mockResolvedValue(undefined);
    await submit(actor);

    expect(screen.queryByText(/Clear it after you use it/)).not.toBeInTheDocument();
    await actor.click(await screen.findByRole("button", { name: "Copy password" }));
    expect(write).toHaveBeenCalledWith("S3cret-pass");
    expect(await screen.findByText("Copied to the clipboard.")).toBeInTheDocument();
    expect(screen.getByText("The password is now on your clipboard. Clear it after you use it.")).toBeInTheDocument();

    write.mockRejectedValue(new Error("denied"));
    await actor.click(screen.getByRole("button", { name: "Copy password" }));
    expect(await screen.findByText(/Could not copy automatically/)).toBeInTheDocument();
  });

  it("does not close on Escape while the password shows; closing wipes it and returns focus", async () => {
    createReplies(created);
    const { actor, queryClient } = await openDialog();
    await submit(actor);
    await screen.findByText("S3cret-pass");

    expect(queryClient.getMutationCache().getAll().some((m) => (m.state.data as { initialPassword?: string } | undefined)?.initialPassword === "S3cret-pass")).toBe(true);

    await actor.keyboard("{Escape}");
    expect(screen.getByText("S3cret-pass")).toBeInTheDocument();
    expect(screen.getByText(/Copy the password before closing/)).toBeInTheDocument();

    await actor.click(screen.getByRole("button", { name: "I've saved it" }));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(screen.queryByText("S3cret-pass")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Create admin for Fit Central" })).toHaveFocus();
    await waitFor(() => expect(queryClient.getMutationCache().getAll()).toHaveLength(0));
  });

  it("closes on Escape before anything was created, without refreshing any data", async () => {
    const { actor, queryClient } = await openDialog();
    const invalidate = vi.spyOn(queryClient, "invalidateQueries");
    await actor.keyboard("{Escape}");

    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(invalidate).not.toHaveBeenCalled();
  });

  it("cannot be dismissed while the request is in flight, so the one-time password is never lost", async () => {
    let release!: () => void;
    const gate = new Promise<void>((resolve) => { release = resolve; });
    createReplies(async () => { await gate; return created(); });
    const { actor } = await openDialog();
    await submit(actor);

    expect(await screen.findByRole("button", { name: "Creating..." })).toBeDisabled();
    expect(screen.getByRole("button", { name: "Cancel" })).toBeDisabled();
    await actor.keyboard("{Escape}");
    await actor.click(screen.getByRole("button", { name: "Cancel" }));
    expect(screen.getByRole("dialog")).toBeInTheDocument();

    release();
    expect(await screen.findByText("S3cret-pass")).toBeInTheDocument();
  });

  it("cannot be dismissed while a password reset is in flight", async () => {
    let release!: () => void;
    const gate = new Promise<void>((resolve) => { release = resolve; });
    createReplies(() => HttpResponse.json({ user }, { status: 200 }));
    server.use(http.post(`${BASE}/platform/users/u1/password-reset`, async () => { await gate; return HttpResponse.json({ userId: "u1", newPassword: "N3w-secret" }); }));
    const { actor } = await openDialog();
    await submit(actor);
    await actor.click(await screen.findByRole("button", { name: "Generate new password" }));

    expect(await screen.findByRole("button", { name: "Generating..." })).toBeDisabled();
    expect(screen.getByRole("button", { name: "Close" })).toBeDisabled();
    await actor.keyboard("{Escape}");
    expect(screen.getByRole("dialog")).toBeInTheDocument();

    release();
    expect(await screen.findByText("N3w-secret")).toBeInTheDocument();
  });

  it("refreshes the dashboard and gym queries only once the password view is closed", async () => {
    createReplies(created);
    const { actor, queryClient } = await openDialog();
    const invalidate = vi.spyOn(queryClient, "invalidateQueries");
    await submit(actor);
    await screen.findByText("S3cret-pass");
    expect(invalidate).not.toHaveBeenCalled();

    await actor.click(screen.getByRole("button", { name: "I've saved it" }));
    const keys = invalidate.mock.calls.map(([filters]) => filters?.queryKey);
    expect(keys).toEqual(expect.arrayContaining([getGetPlatformDashboardQueryKey(), getGetGymQueryKey("g1"), getListGymsQueryKey()]));
  });

  it("refreshes the same queries when the replay view is closed", async () => {
    createReplies(() => HttpResponse.json({ user }, { status: 200 }));
    const { actor, queryClient } = await openDialog();
    const invalidate = vi.spyOn(queryClient, "invalidateQueries");
    await submit(actor);
    await actor.click(await screen.findByRole("button", { name: "Close" }));

    expect(invalidate.mock.calls.map(([filters]) => filters?.queryKey)).toEqual(expect.arrayContaining([getGetPlatformDashboardQueryKey()]));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("explains a 200 replay without a password and offers a new one through the reset endpoint", async () => {
    createReplies(() => HttpResponse.json({ user }, { status: 200 }));
    server.use(http.post(`${BASE}/platform/users/u1/password-reset`, () => HttpResponse.json({ userId: "u1", newPassword: "N3w-secret" })));
    const { actor, queryClient } = await openDialog();
    await submit(actor);

    expect(await screen.findByText(/already created by this request/)).toBeInTheDocument();
    expect(screen.queryByText("S3cret-pass")).not.toBeInTheDocument();

    await actor.click(screen.getByRole("button", { name: "Generate new password" }));
    expect(await screen.findByText("N3w-secret")).toBeInTheDocument();
    expect(screen.getByText(/will not be shown again/)).toBeInTheDocument();
    expect(queryClient.getMutationCache().getAll().some((m) => (m.state.data as { newPassword?: string } | undefined)?.newPassword === "N3w-secret")).toBe(true);

    await actor.click(screen.getByRole("button", { name: "I've saved it" }));
    expect(screen.queryByText("N3w-secret")).not.toBeInTheDocument();
    await waitFor(() => expect(queryClient.getMutationCache().getAll()).toHaveLength(0));
  });

  it("reuses the key when retrying the same request and changes it when the request changes", async () => {
    const calls = createReplies(() => problem(503, "SERVICE_UNAVAILABLE"), () => problem(409, "USERNAME_TAKEN"), created);
    const { actor } = await openDialog();
    await submit(actor);
    expect(await screen.findByRole("alert")).toHaveTextContent("temporarily unavailable");

    await actor.click(screen.getByRole("button", { name: "Create admin" }));
    await waitFor(() => expect(calls).toHaveLength(2));
    expect(calls[1]!.key).toBe(calls[0]!.key);
    expect(await screen.findByText("This username is already taken in this gym.")).toBeInTheDocument();

    await submit(actor, "ana2");
    await screen.findByText("S3cret-pass");
    expect(calls[2]!.key).not.toBe(calls[0]!.key);
  });

  it("reuses the original key when the request returns to an earlier value after a failure", async () => {
    const calls = createReplies(() => problem(503, "SERVICE_UNAVAILABLE"), () => problem(503, "SERVICE_UNAVAILABLE"), () => problem(503, "SERVICE_UNAVAILABLE"));
    const { actor } = await openDialog();
    await submit(actor, "ana");
    await waitFor(() => expect(calls).toHaveLength(1));
    await submit(actor, "ana2");
    await waitFor(() => expect(calls).toHaveLength(2));
    await submit(actor, "ana");
    await waitFor(() => expect(calls).toHaveLength(3));

    expect(calls[1]!.key).not.toBe(calls[0]!.key);
    expect(calls[2]!.key).toBe(calls[0]!.key);
  });

  it.each([
    [409, "IDEMPOTENCY_KEY_REUSED", "This request key was already used with different data."],
    [400, "VALIDATION_FAILED", "Some of the data you entered is not valid."],
  ])("maps %s %s to a translated message", async (status, code, text) => {
    createReplies(() => problem(status, code));
    const { actor } = await openDialog();
    await submit(actor);

    expect(await screen.findByRole("alert")).toHaveTextContent(text);
  });
  it("asks the browser to confirm leaving the page while the password shows, not before", async () => {
    createReplies(created);
    const unloadBlocked = () => {
      const event = new Event("beforeunload", { cancelable: true });
      window.dispatchEvent(event);
      return event.defaultPrevented;
    };
    const { actor } = await openDialog();
    expect(unloadBlocked()).toBe(false);
    await submit(actor);

    expect(await screen.findByText("S3cret-pass")).toBeInTheDocument();
    expect(unloadBlocked()).toBe(true);
    await actor.click(screen.getByRole("button", { name: "I've saved it" }));
    await waitFor(() => expect(unloadBlocked()).toBe(false));
  });
});
