import { render, screen, waitFor } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { useNavigationGuard } from "./useNavigationGuard";

function Harness({ active }: Readonly<{ active: boolean }>) {
  const backAttempted = useNavigationGuard(active);
  return <p>{backAttempted ? "back blocked" : "idle"}</p>;
}

const guarded = () => (window.history.state as { navGuard?: string } | null)?.navGuard !== undefined;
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

  it("leaves the history alone on deactivation when the user already moved on to another entry", async () => {
    window.history.replaceState({ idx: 4 }, "", "/admin/members");
    const view = render(<Harness active />);
    window.history.pushState({ idx: 5 }, "", "/admin/members/m1");
    view.rerender(<Harness active={false} />);
    await new Promise((resolve) => setTimeout(resolve, 50));

    expect(window.location.pathname).toBe("/admin/members/m1");
    expect(window.history.state).toMatchObject({ idx: 5 });
  });

  it("does not remove a sentinel that belongs to another guard", async () => {
    window.history.replaceState({ idx: 6 }, "", "/admin/members");
    const view = render(<Harness active />);
    window.history.pushState({ idx: 7, navGuard: true }, "", "/admin/members/m2");
    view.rerender(<Harness active={false} />);
    await new Promise((resolve) => setTimeout(resolve, 50));

    expect(window.location.pathname).toBe("/admin/members/m2");
    expect(window.history.state).toMatchObject({ idx: 7 });
  });

  it("starts a new activation without the previous back-blocked report", async () => {
    window.history.replaceState({ idx: 8 }, "", "/admin/members");
    const view = render(<Harness active />);
    const popped = nextPopstate();
    window.history.back();
    await popped;
    expect(await screen.findByText("back blocked")).toBeInTheDocument();
    const closed = nextPopstate();
    view.rerender(<Harness active={false} />);
    await closed;
    view.rerender(<Harness active />);

    expect(screen.getByText("idle")).toBeInTheDocument();
  });
});
