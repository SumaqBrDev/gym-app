import { act, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { describe, expect, it, vi } from "vitest";
import { Dialog } from "./Dialog";

function Harness({ onEscape }: Readonly<{ onEscape?: () => void }>) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <button type="button" onClick={() => setOpen(true)}>open</button>
      {open ? (
        <Dialog title="Sample dialog" onEscape={onEscape ?? (() => setOpen(false))}>
          <button type="button">first</button>
          <button type="button">last</button>
        </Dialog>
      ) : null}
    </>
  );
}

describe("Dialog", () => {
  it("is a labelled modal dialog and focuses its first control", async () => {
    render(<Harness />);
    await userEvent.setup().click(screen.getByRole("button", { name: "open" }));

    const dialog = screen.getByRole("dialog", { name: "Sample dialog" });
    expect(dialog).toHaveAttribute("aria-modal", "true");
    expect(screen.getByRole("button", { name: "first" })).toHaveFocus();
  });

  it("traps Tab and Shift+Tab inside the dialog", async () => {
    const user = userEvent.setup();
    render(<Harness />);
    await user.click(screen.getByRole("button", { name: "open" }));

    await user.tab();
    expect(screen.getByRole("button", { name: "last" })).toHaveFocus();
    await user.tab();
    expect(screen.getByRole("button", { name: "first" })).toHaveFocus();
    await user.tab({ shift: true });
    expect(screen.getByRole("button", { name: "last" })).toHaveFocus();
  });

  it("reports Escape and returns focus to the trigger once it unmounts", async () => {
    const user = userEvent.setup();
    render(<Harness />);
    await user.click(screen.getByRole("button", { name: "open" }));
    await user.keyboard("{Escape}");

    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "open" })).toHaveFocus();
  });

  it("does not close by itself: Escape only calls the handler", async () => {
    const onEscape = vi.fn();
    const user = userEvent.setup();
    render(<Harness onEscape={onEscape} />);
    await user.click(screen.getByRole("button", { name: "open" }));
    await user.keyboard("{Escape}");

    expect(onEscape).toHaveBeenCalledTimes(1);
    expect(screen.getByRole("dialog")).toBeInTheDocument();
  });

  it("wraps Shift+Tab inside the trap when focus is on the panel itself", async () => {
    const user = userEvent.setup();
    render(<Harness />);
    await user.click(screen.getByRole("button", { name: "open" }));
    screen.getByRole("dialog").focus();

    await user.tab({ shift: true });
    expect(screen.getByRole("button", { name: "last" })).toHaveFocus();
  });

  it("pulls focus back into the dialog when it sits outside and Tab is pressed", async () => {
    const user = userEvent.setup();
    render(<Harness />);
    await user.click(screen.getByRole("button", { name: "open" }));
    screen.getByRole("button", { name: "open" }).focus();

    await user.tab();
    expect(screen.getByRole("button", { name: "first" })).toHaveFocus();
  });

  it("reports Escape even when focus is outside the panel", async () => {
    const onEscape = vi.fn();
    const user = userEvent.setup();
    render(<Harness onEscape={onEscape} />);
    await user.click(screen.getByRole("button", { name: "open" }));
    screen.getByRole("button", { name: "open" }).focus();
    await user.keyboard("{Escape}");

    expect(onEscape).toHaveBeenCalledTimes(1);
  });

  it("renders in a portal on document.body and makes the rest of the page inert while open", async () => {
    const user = userEvent.setup();
    const { container } = render(<Harness />);
    await user.click(screen.getByRole("button", { name: "open" }));

    expect(screen.getByRole("dialog").parentElement?.parentElement).toBe(document.body);
    expect(container).toHaveAttribute("inert");
    await user.keyboard("{Escape}");
    expect(container).not.toHaveAttribute("inert");
    expect(screen.getByRole("button", { name: "open" })).toHaveFocus();
  });

  it("moves focus into the content when the view switches and the focused control disappears", async () => {
    const user = userEvent.setup();
    function Views() {
      const [step, setStep] = useState<"form" | "done">("form");
      return (
        <Dialog title={step} onEscape={() => undefined}>
          {step === "form" ? <input aria-label="name" onKeyDown={(event) => event.key === "Enter" && setStep("done")} /> : <button type="button">finish</button>}
        </Dialog>
      );
    }
    render(<Views />);
    await user.type(screen.getByRole("textbox", { name: "name" }), "{Enter}");

    expect(screen.getByRole("button", { name: "finish" })).toHaveFocus();
  });
  it("keeps focus on the panel when the user clicks dialog text and the dialog re-renders later", async () => {
    const user = userEvent.setup();
    let rerenderDialog: () => void = () => undefined;
    function Texty() {
      const [count, setCount] = useState(0);
      rerenderDialog = () => setCount((value) => value + 1);
      return (
        <Dialog title="Texty" onEscape={() => undefined}>
          <p>some explanation</p>
          <button type="button">bump {count}</button>
        </Dialog>
      );
    }
    render(<Texty />);
    await user.click(screen.getByText("some explanation"));
    expect(screen.getByRole("dialog")).toHaveFocus();
    act(() => rerenderDialog());

    expect(screen.getByRole("button", { name: "bump 1" })).toBeInTheDocument();
    expect(screen.getByRole("dialog")).toHaveFocus();
  });

  it("restores focus to the first control when a pending state ends or an error appears without a title change", async () => {
    const user = userEvent.setup();
    function Pending() {
      const [state, setState] = useState<"idle" | "pending" | "failed">("idle");
      return (
        <Dialog title="Stable title" onEscape={() => undefined}>
          {state === "pending" ? <p>working</p> : <button type="button" onClick={() => { setState("pending"); setTimeout(() => setState("failed"), 0); }}>send</button>}
          {state === "failed" ? <p role="alert">failed</p> : null}
        </Dialog>
      );
    }
    render(<Pending />);
    await user.click(screen.getByRole("button", { name: "send" }));
    expect(await screen.findByRole("alert")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "send" })).toHaveFocus();
  });
});
