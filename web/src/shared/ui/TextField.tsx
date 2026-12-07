import { useId, type InputHTMLAttributes } from "react";

interface TextFieldProps extends Omit<InputHTMLAttributes<HTMLInputElement>, "id"> {
  readonly label: string;
  readonly hint?: string;
  readonly error?: string;
}

/** Labelled input; the hint and error are linked through `aria-describedby`. */
export function TextField({ label, hint, error, ...inputProps }: Readonly<TextFieldProps>) {
  const id = useId();
  const hintId = `${id}-hint`;
  const errorId = `${id}-error`;
  const describedBy = [hint ? hintId : null, error ? errorId : null].filter(Boolean).join(" ") || undefined;

  return (
    <div className="flex flex-col gap-gutter-xs">
      <label htmlFor={id} className="text-body-sm font-label text-light-on-surface">
        {label}
      </label>
      <input
        {...inputProps}
        id={id}
        aria-invalid={error ? true : undefined}
        aria-describedby={describedBy}
        className="min-h-12 rounded-md border border-light-outline bg-light-surface-container-lowest px-gutter-sm text-body-md text-light-on-surface focus:outline-2 focus:outline-light-primary"
      />
      {hint ? (
        <p id={hintId} className="text-body-sm text-light-on-surface-variant">
          {hint}
        </p>
      ) : null}
      {error ? (
        <p id={errorId} role="alert" className="text-body-sm text-light-error">
          {error}
        </p>
      ) : null}
    </div>
  );
}
