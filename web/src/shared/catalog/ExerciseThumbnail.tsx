import { useState } from "react";
import type { ExerciseImage, ExerciseMediaType } from "../api/generated/model";
import { inPositionOrder } from "./galleryOrder";

interface ExerciseThumbnailProps {
  readonly images: readonly ExerciseImage[];
  readonly mediaType?: ExerciseMediaType | null;
  readonly mediaUrl?: string | null;
}

/** The URL of the thumbnail: the first gallery image, else the legacy media when it is a still or an animation (a video has no thumbnail). */
function thumbnailUrl({ images, mediaType, mediaUrl }: ExerciseThumbnailProps): string | null {
  const first = inPositionOrder(images)[0];
  if (first) return first.url;
  return mediaUrl && (mediaType === "IMAGE" || mediaType === "ANIMATION") ? mediaUrl : null;
}

/** Small decorative picture for a list row (the name is next to it); gone when there is none or it fails to load. */
export function ExerciseThumbnail(props: Readonly<ExerciseThumbnailProps>) {
  const url = thumbnailUrl(props);
  const [failedUrl, setFailedUrl] = useState<string | null>(null);
  if (!url || failedUrl === url) return null;
  return <img src={url} alt="" loading="lazy" decoding="async" onError={() => setFailedUrl(url)} className="size-12 shrink-0 rounded-md bg-light-surface-container object-cover" />;
}
