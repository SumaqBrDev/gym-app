import { useEffect, useId, useRef, type ReactNode } from "react";
import { createPortal } from "react-dom";

interface DialogProps {
  readonly title: string;
  /** Called on Escape; the owner decides whether the dialog may close. */
  readonly onEscape: () => void;
  readonly children: ReactNode;
}

const FOCUSABLE = 'a[href], button:not([disabled]), input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])';

/**
 * Accessible modal built on `role="dialog"` (no `<dialog>.showModal`), rendered in a portal on `document.body`.
 * Labelled, focus trapped (Tab and Shift+Tab wrap, even when focus sits on the panel or outside it), the rest of the
 * page is made `inert` while open, Escape is reported to the owner, and focus returns to the previously focused
 * element on unmount. Focus lost inside the dialog (control removed or disabled, view switch, error shown) moves back to the first control. Mount it to open, unmount it to close.
 */
export function Dialog({ title, onEscape, children }: DialogProps) {
  const titleId = useId();
  const overlayRef = useRef<HTMLDivElement>(null);
  const panelRef = useRef<HTMLDivElement>(null);
  // True while the panel holds focus only because it had no control to give it to (not because the user clicked its text).
  const panelIsFallback = useRef(false);
  const onEscapeRef = useRef(onEscape);
  useEffect(() => {
    onEscapeRef.current = onEscape;
  });

  useEffect(() => {
    const panel = panelRef.current;
    const overlay = overlayRef.current;
    if (!panel || !overlay) return;
    const trigger = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    const inerted = Array.from(document.body.children).filter((node): node is HTMLElement => node instanceof HTMLElement && node !== overlay && !node.hasAttribute("inert"));
    inerted.forEach((node) => node.setAttribute("inert", ""));
    const initial = panel.querySelector<HTMLElement>(FOCUSABLE);
    panelIsFallback.current = !initial;
    (initial ?? panel).focus();

    function onKeyDown(event: globalThis.KeyboardEvent) {
      if (event.key === "Escape") {
        event.preventDefault();
        onEscapeRef.current();
        return;
      }
      if (event.key !== "Tab" || !panel) return;
      const items = Array.from(panel.querySelectorAll<HTMLElement>(FOCUSABLE));
      const first = items[0];
      const last = items[items.length - 1];
      if (!first || !last) {
        event.preventDefault();
        return;
      }
      const active = document.activeElement;
      if (!(active instanceof Node) || active === panel || !panel.contains(active)) {
        event.preventDefault();
        (event.shiftKey ? last : first).focus();
      } else if (event.shiftKey && active === first) {
        event.preventDefault();
        last.focus();
      } else if (!event.shiftKey && active === last) {
        event.preventDefault();
        first.focus();
      }
    }

    document.addEventListener("keydown", onKeyDown);
    return () => {
      document.removeEventListener("keydown", onKeyDown);
      inerted.forEach((node) => node.removeAttribute("inert"));
      trigger?.focus();
    };
  }, []);

  // After any render, if focus was lost (its control was removed or disabled, e.g. a pending state started or ended,
  // an error appeared, or the view switched) move it to the first control so keyboard users are never stranded.
  // Focus resting on the panel itself is not "lost" unless the panel only got it as a fallback and a control is back,
  // so clicking dialog text does not pull focus away.
  useEffect(() => {
    const panel = panelRef.current;
    if (!panel) return;
    const active = document.activeElement;
    const first = panel.querySelector<HTMLElement>(FOCUSABLE);
    const lost = !(active instanceof HTMLElement) || !panel.contains(active) || active.matches(":disabled") || (active === panel && panelIsFallback.current && first !== null);
    if (!lost) {
      if (active !== panel) panelIsFallback.current = false;
      return;
    }
    panelIsFallback.current = !first;
    (first ?? panel).focus();
  });

  return createPortal(
    <div ref={overlayRef} className="fixed inset-0 z-10 flex items-end justify-center bg-black/40 p-gutter-md md:items-center">
      <div
        ref={panelRef}
        role="dialog"
        aria-modal="true"
        aria-labelledby={titleId}
        tabIndex={-1}
        className="flex max-h-full w-full max-w-md flex-col gap-gutter-md overflow-y-auto rounded-md bg-light-surface-container-lowest p-gutter-lg focus:outline-none"
      >
        <h2 id={titleId} className="font-headline text-headline-md text-light-primary">
          {title}
        </h2>
        {children}
      </div>
    </div>,
    document.body,
  );
}
