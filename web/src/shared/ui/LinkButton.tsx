import { Link, type LinkProps } from "react-router";

interface LinkButtonProps extends LinkProps {
  readonly variant?: "primary" | "secondary";
}

/** A router link that looks like {@link Button} (48px touch target). */
export function LinkButton({ variant = "primary", className = "", ...props }: Readonly<LinkButtonProps>) {
  const tone =
    variant === "primary"
      ? "bg-light-primary text-light-on-primary"
      : "border border-light-outline bg-transparent text-light-on-surface";
  return (
    <Link
      {...props}
      className={`inline-flex min-h-12 items-center justify-center rounded-md px-gutter-md text-body-md font-label ${tone} ${className}`}
    />
  );
}
