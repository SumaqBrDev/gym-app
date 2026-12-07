import { useId } from "react";
import { useTranslation } from "react-i18next";
import type { ExerciseMediaType } from "../api/generated/model";

interface ExerciseMediaProps {
  readonly name: string;
  readonly mediaType?: ExerciseMediaType | null;
  readonly mediaUrl?: string | null;
  /** Called when the signed URL stops loading; the owner refreshes it. */
  readonly onError?: () => void;
  /** Called once the media has loaded, which re-arms the retry of the owner. */
  readonly onLoad?: () => void;
}

/** Preview of an exercise's media: a video player for videos, an image for images and animations, a note when there is none. */
export function ExerciseMedia({ name, mediaType, mediaUrl, onError, onLoad }: Readonly<ExerciseMediaProps>) {
  const { t } = useTranslation();
  const noteId = useId();
  if (!mediaUrl) return <p className="text-body-md text-light-on-surface-variant">{t("catalog.media.none")}</p>;
  if (mediaType === "VIDEO") {
    return (
      <div className="flex flex-col gap-gutter-xs">
        <video src={mediaUrl} controls preload="metadata" onError={onError} onLoadedData={onLoad} aria-label={name} aria-describedby={noteId} className="w-full max-w-xl rounded-md bg-light-surface-container" />
        <p id={noteId} className="text-body-sm text-light-on-surface-variant">{t("catalog.media.noCaptions")}</p>
      </div>
    );
  }
  return <img src={mediaUrl} onError={onError} onLoad={onLoad} alt={name} className="max-h-96 w-full max-w-xl rounded-md object-contain" />;
}
