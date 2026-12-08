import type { QueryKey } from "@tanstack/react-query";
import { useState, type KeyboardEvent, type PointerEvent } from "react";
import { useTranslation } from "react-i18next";
import type { ExerciseImage } from "../api/generated/model";
import { useSignedUrlRefreshOnError } from "../media/useSignedUrlRefreshOnError";
import { inPositionOrder } from "./galleryOrder";
import { Button } from "../ui/Button";

/** Horizontal distance in pixels a drag needs to count as a swipe. */
const SWIPE_THRESHOLD = 40;

type StepLabel = "start" | "key" | "end";

/** Label of the step at `index` (0-based) in a gallery of `total` images: start, key movement and end; two images are start and end. */
function stepLabel(index: number, total: number): StepLabel {
  if (index === 0) return "start";
  return index === total - 1 ? "end" : "key";
}

interface SlideProps {
  readonly image: ExerciseImage;
  readonly alt: string;
  readonly active: boolean;
  readonly eager: boolean;
  readonly queryKey: QueryKey;
}

/** One image. A failed load refreshes the signed URL once (through the owner's query); while it still fails, a note replaces the image. */
function Slide({ image, alt, active, eager, queryKey }: Readonly<SlideProps>) {
  const { t } = useTranslation();
  const [failedUrl, setFailedUrl] = useState<string | null>(null);
  const refresh = useSignedUrlRefreshOnError(image.url, queryKey);
  const failed = failedUrl === image.url;
  return (
    <div role="group" aria-roledescription="slide" hidden={!active} className="flex size-full items-center justify-center">
      {failed ? (
        <p className="text-body-md text-light-on-surface-variant">{t("catalog.carousel.unavailable")}</p>
      ) : (
        <img
          src={image.url}
          alt={alt}
          draggable={false}
          loading={eager ? "eager" : "lazy"} decoding="async"
          onError={() => { setFailedUrl(image.url); refresh.onError(); }}
          onLoad={() => { setFailedUrl(null); refresh.onLoad(); }}
          className="size-full object-contain transition-opacity motion-reduce:transition-none"
        />
      )}
    </div>
  );
}

interface ExerciseCarouselProps {
  readonly name: string;
  /** The gallery in position order. */
  readonly images: readonly ExerciseImage[];
  /** Query that carries the signed URLs; invalidated (once per failure streak) when one stops loading. */
  readonly queryKey: QueryKey;
}

/**
 * The step-by-step images of an exercise: swipe, previous/next buttons, arrow keys and a position indicator announced politely.
 * It never advances on its own and renders nothing when there are no images.
 */
export function ExerciseCarousel({ name, images: unsorted, queryKey }: Readonly<ExerciseCarouselProps>) {
  const { t } = useTranslation();
  const [requested, setRequested] = useState(0);
  const [dragStart, setDragStart] = useState<number | null>(null);
  const images = inPositionOrder(unsorted);
  if (images.length === 0) return null;
  const total = images.length;
  const index = Math.min(requested, total - 1);
  const go = (target: number) => setRequested(Math.max(0, Math.min(total - 1, target)));
  const label = (position: number) => t(`catalog.carousel.labels.${stepLabel(position, total)}`);
  const altOf = (position: number) => (total === 1 ? name : t("catalog.carousel.step", { name, position: position + 1, total, label: label(position) }));

  function onKeyDown(event: KeyboardEvent) {
    if (event.key === "ArrowRight") go(index + 1);
    else if (event.key === "ArrowLeft") go(index - 1);
    else return;
    event.preventDefault();
  }
  function onPointerUp(event: PointerEvent) {
    if (dragStart !== null) {
      const distance = event.clientX - dragStart;
      if (Math.abs(distance) >= SWIPE_THRESHOLD) go(index + (distance < 0 ? 1 : -1));
    }
    setDragStart(null);
  }

  return (
    <section aria-roledescription="carousel" aria-label={t("catalog.carousel.label", { name })} tabIndex={0} onKeyDown={onKeyDown} className="flex w-full max-w-xl flex-col gap-gutter-sm rounded-md focus-visible:outline-2 focus-visible:outline-light-primary">
      <div data-testid="carousel-stage" onPointerDown={(event) => setDragStart(event.clientX)} onPointerUp={onPointerUp} onPointerCancel={() => setDragStart(null)} className="aspect-[4/3] touch-pan-y select-none overflow-hidden rounded-md bg-light-surface-container">
        {images.map((image, position) => <Slide key={image.mediaId} image={image} alt={altOf(position)} active={position === index} eager={Math.abs(position - index) <= 1} queryKey={queryKey} />)}
      </div>
      {total > 1 ? (
        <div className="flex items-center justify-between gap-gutter-sm">
          <Button type="button" variant="secondary" aria-disabled={index === 0} onClick={() => go(index - 1)}>{t("catalog.carousel.previous")}</Button>
          <p aria-live="polite" aria-atomic="true" className="text-body-md text-light-on-surface-variant">{t("catalog.carousel.position", { label: label(index), position: index + 1, total })}</p>
          <Button type="button" variant="secondary" aria-disabled={index === total - 1} onClick={() => go(index + 1)}>{t("catalog.carousel.next")}</Button>
        </div>
      ) : null}
    </section>
  );
}
