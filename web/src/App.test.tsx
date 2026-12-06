import { screen } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "./App";
import { renderWithProviders } from "./test/renderWithProviders";

const clerk = vi.hoisted(() => ({ auth: { isLoaded: true, isSignedIn: false } }));

vi.mock("@clerk/react", () => ({
  useAuth: () => clerk.auth,
  useSignIn: () => ({ signIn: { status: "needs_first_factor", password: vi.fn(), finalize: vi.fn() }, errors: { fields: {} }, fetchStatus: "idle" }),
}));
vi.mock("./features/session/SessionGate", () => ({ SessionGate: () => <p>session gate</p> }));

beforeEach(() => {
  clerk.auth = { isLoaded: true, isSignedIn: false };
});

describe("App", () => {
  it("waits for Clerk before deciding", async () => {
    clerk.auth = { isLoaded: false, isSignedIn: false };
    await renderWithProviders(<App />);

    expect(screen.getByRole("heading", { name: "Loading..." })).toBeInTheDocument();
  });

  it("shows the login form, in the browser language, when signed out", async () => {
    await renderWithProviders(<App />, { language: "pt-BR" });

    expect(screen.getByRole("heading", { name: "Entrar" })).toBeInTheDocument();
  });

  it("shows the password-changed notice after a forced password change", async () => {
    await renderWithProviders(<App />, { route: "/?notice=password-changed" });

    expect(screen.getByRole("status")).toHaveTextContent("Your password was changed");
  });

  it("hands a signed-in user to the session gate", async () => {
    clerk.auth = { isLoaded: true, isSignedIn: true };
    await renderWithProviders(<App />);

    expect(screen.getByText("session gate")).toBeInTheDocument();
  });
});

describe("App cache hygiene", () => {
  it("drops cached API data once signed out so the next user never sees it", async () => {
    clerk.auth = { isLoaded: true, isSignedIn: true };
    const { queryClient, rerenderUi } = await renderWithProviders(<App />);
    queryClient.setQueryData(["/me"], { id: "previous-user" });

    clerk.auth = { isLoaded: true, isSignedIn: false };
    rerenderUi(<App />);

    await vi.waitFor(() => expect(queryClient.getQueryCache().getAll()).toHaveLength(0));
  });
});
