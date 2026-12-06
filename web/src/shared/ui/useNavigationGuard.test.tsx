import { render, screen, waitFor } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { useNavigationGuard } from "./useNavigationGuard";

function Harness({ active }: Readonly<{ active: boolean }>) {
  const backAttempted = useNavigationGuard(active);
  return <p>{backAttempted ? "back blocked" : "idle"}</p>;
}

const guarded = () => (window.history.state as { navGuard?: boolean } | null)?.navGuard === true;
const nextPopstate = () => new Promise<void>((resolve) => window.addEventListener("popstate", () => resolve(), { once: true }));

describe("useNavigationGuard", () => {
  it("keeps the page when Back is pressed while active and reports the attempt", async () => {
    window.history.replaceState({ idx: 3 }, "", "/admin/members");
    const lengthBefore = window.history.length;
    render(<Harness active />);

    expect(window.history.length).toBe(lengthBefore + 1);
    expect(guarded()).toBe(true);
    const popped = nextPopstate();
    window.history.back();
    await popped;

    expect(await screen.findByText("back blocked")).toBeInTheDocument();
    await waitFor(() => expect(guarded()).toBe(true));
    expect(window.location.pathname).toBe("/admin/members");
    expect(window.history.state).toMatchObject({ idx: 3 });
  });

  it("does not touch the history while inactive", () => {
    window.history.replaceState({ idx: 1 }, "", "/admin/members");
    const lengthBefore = window.history.length;
    render(<Harness active={false} />);

    expect(window.history.length).toBe(lengthBefore);
    expect(guarded()).toBe(false);
  });

  it("removes its sentinel entry when it deactivates", async () => {
    window.history.replaceState({ idx: 2 }, "", "/admin/members");
    const view = render(<Harness active />);
    expect(guarded()).toBe(true);
    const popped = nextPopstate();
    view.rerender(<Harness active={false} />);
    await popped;

    expect(guarded()).toBe(false);
    expect(screen.getByText("idle")).toBeInTheDocument();
  });
});
