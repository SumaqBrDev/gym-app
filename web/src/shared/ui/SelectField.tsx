import { useId, type ReactNode, type SelectHTMLAttributes } from "react";

interface SelectFieldProps extends Omit<SelectHTMLAttributes<HTMLSelectElement>, "id"> {
  readonly label: string;
  readonly error?: string;
  readonly children: ReactNode;
}

/** Labelled native select; the error is linked through `aria-describedby`. */
export function SelectField({ label, error, children, ...selectProps }: Readonly<SelectFieldProps>) {
  const id = useId();
  const errorId = `${id}-error`;

  return (
    <div className="flex flex-col gap-gutter-xs">
      <label htmlFor={id} className="text-body-sm font-label text-light-on-surface">
        {label}
      </label>
      <select
        {...selectProps}
        id={id}
        aria-invalid={error ? true : undefined}
        aria-describedby={error ? errorId : undefined}
        className="min-h-12 rounded-md border border-light-outline bg-light-surface-container-lowest px-gutter-sm text-body-md text-light-on-surface focus:outline-2 focus:outline-light-primary"
      >
        {children}
      </select>
      {error ? (
        <p id={errorId} role="alert" className="text-body-sm text-light-error">
          {error}
        </p>
      ) : null}
    </div>
  );
}
