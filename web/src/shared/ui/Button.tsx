import type { ComponentProps } from "react";

interface ButtonProps extends ComponentProps<"button"> {
  readonly variant?: "primary" | "secondary";
}

/** Touch-friendly button (48px minimum height). */
export function Button({ variant = "primary", className = "", ...props }: Readonly<ButtonProps>) {
  const tone =
    variant === "primary"
      ? "bg-light-primary text-light-on-primary"
      : "border border-light-outline bg-transparent text-light-on-surface";
  return (
    <button
      {...props}
      className={`min-h-12 rounded-md px-gutter-md text-body-md font-label disabled:opacity-60 aria-disabled:opacity-60 ${tone} ${className}`}
    />
  );
}
