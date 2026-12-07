import { useEffect, useId, type ChangeEvent } from "react";
import { useTranslation } from "react-i18next";
import { ACCEPTED_TYPES, type UploadPurpose } from "./mediaRules";
import { useMediaUpload } from "./useMediaUpload";

interface MediaPickerProps {
  readonly label: string;
  readonly purpose: UploadPurpose;
  readonly hint?: string;
  readonly disabled?: boolean;
  /** Called when the user picks a file, before anything is validated or sent. */
  readonly onStart?: () => void;
  /** Called whenever an upload starts or ends, so the owner can hold back a submit that would miss the media. */
  readonly onUploadingChange?: (uploading: boolean) => void;
  /** Called with the id of the media once the upload was verified (READY). */
  readonly onUploaded: (mediaId: string) => void;
}

/** Labelled file input that uploads the chosen file for `purpose`; progress is announced politely and failures are shown as an alert. */
export function MediaPicker({ label, purpose, hint, disabled, onStart, onUploadingChange, onUploaded }: Readonly<MediaPickerProps>) {
  const { t } = useTranslation();
  const id = useId();
  const hintId = `${id}-hint`;
  const { upload, status, percent, errorKey } = useMediaUpload();

  const uploading = status === "uploading";
  useEffect(() => {
    onUploadingChange?.(uploading);
  }, [uploading, onUploadingChange]);

  async function handleChange(event: ChangeEvent<HTMLInputElement>) {
    const input = event.target;
    const file = input.files?.[0];
    if (!file) return;
    onStart?.();
    const mediaId = await upload(file, purpose);
    // Clearing the input lets the user pick the same file again after a failure.
    input.value = "";
    if (mediaId) onUploaded(mediaId);
  }

  return (
    <div className="flex flex-col gap-gutter-xs">
      <label htmlFor={id} className="text-body-sm font-label text-light-on-surface">{label}</label>
      <input
        id={id}
        type="file"
        accept={ACCEPTED_TYPES[purpose].join(",")}
        disabled={disabled || uploading}
        aria-describedby={hint ? hintId : undefined}
        onChange={(event) => void handleChange(event)}
        className="text-body-md text-light-on-surface"
      />
      {hint ? <p id={hintId} className="text-body-sm text-light-on-surface-variant">{hint}</p> : null}
      <div aria-live="polite" className="text-body-sm text-light-on-surface-variant">
        {uploading ? (
          <>
            <progress max={100} value={percent} aria-label={label} className="w-full" />
            <span>{t("media.uploading", { percent })}</span>
          </>
        ) : null}
      </div>
      {errorKey ? <p role="alert" className="text-body-sm text-light-error">{t([errorKey, "errors.UNKNOWN"])}</p> : null}
    </div>
  );
}
