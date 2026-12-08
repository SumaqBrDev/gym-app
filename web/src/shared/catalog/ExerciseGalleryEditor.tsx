import { useId, useState, type ChangeEvent } from "react";
import { useTranslation } from "react-i18next";
import type { ExerciseImage } from "../api/generated/model";
import { useMediaUpload } from "../media/useMediaUpload";
import { Button } from "../ui/Button";
import { inPositionOrder } from "./galleryOrder";

/** The gallery holds at most this many images (the API refuses more). */
const MAX_IMAGES = 3;
/** Content types a gallery image can have; narrower than `EXERCISE_MEDIA`, which also takes gif and mp4. */
const IMAGE_TYPES = ["image/png", "image/jpeg", "image/webp"];

/** One slot of the draft gallery. Identity is the media id; the preview URL is always read from the current `images`, never stored. */
interface Item {
  readonly mediaId: string;
  /** Set for images uploaded in this session, which have no URL yet. */
  readonly fileName?: string;
}

interface ExerciseGalleryEditorProps {
  /** The saved gallery. Remount (change `key`) to adopt a new server copy. */
  readonly images: readonly ExerciseImage[];
  readonly pending: boolean;
  /** Translated failure of the last save, shown as an alert. */
  readonly errorMessage?: string | null;
  /** Called with the media ids in their final order. */
  readonly onSave: (mediaIds: string[]) => void;
  /** Called whenever the user changes the draft (add, move, remove), so the owner can drop a stale save error. */
  readonly onEdit?: () => void;
}

/** Preview of a saved image; a failed load falls back to the slot name. */
function Preview({ url, label }: Readonly<{ url: string; label: string }>) {
  const [failedUrl, setFailedUrl] = useState<string | null>(null);
  if (failedUrl === url) return <span className="text-body-md text-light-on-surface">{label}</span>;
  return <img src={url} alt={label} decoding="async" onError={() => setFailedUrl(url)} className="size-16 rounded-md bg-light-surface-container object-cover" />;
}

/**
 * Edits the gallery of an exercise: up to 3 images uploaded through the media flow, reordered with buttons and removed.
 * Nothing is sent until Save; the owner performs the PUT and refreshes its queries.
 */
export function ExerciseGalleryEditor({ images, pending, errorMessage, onSave, onEdit }: Readonly<ExerciseGalleryEditorProps>) {
  const { t } = useTranslation();
  const inputId = useId();
  const { upload, status, errorKey } = useMediaUpload();
  const ordered = inPositionOrder(images);
  const urls = new Map(ordered.map((image) => [image.mediaId, image.url]));
  const [items, setItems] = useState<Item[]>(() => ordered.map(({ mediaId }) => ({ mediaId })));
  const [typeRefused, setTypeRefused] = useState(false);
  const saved = ordered.map((image) => image.mediaId).join();
  const dirty = items.map((item) => item.mediaId).join() !== saved;
  const uploading = status === "uploading";
  const full = items.length >= MAX_IMAGES;
  const failure = typeRefused ? t("catalog.gallery.badType") : errorKey ? t(errorKey) : null;

  async function onPick(event: ChangeEvent<HTMLInputElement>) {
    const input = event.target;
    const file = input.files?.[0];
    input.value = "";
    if (!file) return;
    setTypeRefused(!IMAGE_TYPES.includes(file.type));
    if (!IMAGE_TYPES.includes(file.type)) return;
    const mediaId = await upload(file, "EXERCISE_MEDIA");
    if (mediaId && items.length < MAX_IMAGES && !items.some((item) => item.mediaId === mediaId)) {
      setItems((current) => (current.length >= MAX_IMAGES || current.some((item) => item.mediaId === mediaId) ? current : [...current, { mediaId, fileName: file.name }]));
      onEdit?.();
    }
  }

  function move(from: number, to: number) {
    if (pending || to < 0 || to >= items.length) return;
    onEdit?.();
    setItems((current) => {
      const next = [...current];
      const [item] = next.splice(from, 1);
      next.splice(to, 0, item!);
      return next;
    });
  }

  return (
    <section aria-labelledby={`${inputId}-title`} className="flex max-w-xl flex-col gap-gutter-sm">
      <h2 id={`${inputId}-title`} className="text-title-md font-title text-light-on-surface">{t("catalog.gallery.title")}</h2>
      <p className="text-body-sm text-light-on-surface-variant">{t("catalog.gallery.hint")}</p>
      {items.length === 0 ? <p className="text-body-md text-light-on-surface-variant">{t("catalog.gallery.empty")}</p> : (
        <ol className="flex flex-col gap-gutter-sm">
          {items.map((item, index) => (
            <li key={item.mediaId} aria-label={t("catalog.gallery.slot", { position: index + 1 })} className="flex flex-wrap items-center gap-gutter-sm rounded-md border border-light-outline-variant p-gutter-sm">
              {urls.has(item.mediaId) ? <Preview url={urls.get(item.mediaId)!} label={t("catalog.gallery.slot", { position: index + 1 })} /> : <span className="text-body-md text-light-on-surface">{t("catalog.gallery.uploaded", { name: item.fileName })}</span>}
              <div className="ml-auto flex flex-wrap gap-gutter-xs">
                <Button type="button" variant="secondary" aria-disabled={pending || index === 0} onClick={() => move(index, index - 1)}>{t("catalog.gallery.moveUp", { position: index + 1 })}</Button>
                <Button type="button" variant="secondary" aria-disabled={pending || index === items.length - 1} onClick={() => move(index, index + 1)}>{t("catalog.gallery.moveDown", { position: index + 1 })}</Button>
                <Button type="button" variant="secondary" disabled={pending} onClick={() => { if (pending) return; setItems((current) => current.filter((other) => other.mediaId !== item.mediaId)); onEdit?.(); }}>{t("catalog.gallery.remove", { position: index + 1 })}</Button>
              </div>
            </li>
          ))}
        </ol>
      )}
      <div className="flex flex-col gap-gutter-xs">
        <label htmlFor={inputId} className="text-body-sm font-label text-light-on-surface">{t("catalog.gallery.add")}</label>
        <input id={inputId} type="file" accept={IMAGE_TYPES.join(",")} disabled={full || uploading || pending} onChange={(event) => void onPick(event)} className="text-body-md text-light-on-surface" />
        {full ? <p className="text-body-sm text-light-on-surface-variant">{t("catalog.gallery.full")}</p> : null}
        {uploading ? <p role="status" className="text-body-sm text-light-on-surface-variant">{t("catalog.gallery.uploadInProgress")}</p> : null}
      </div>
      {failure ?? errorMessage ? <p role="alert" className="text-body-md text-light-error">{failure ?? errorMessage}</p> : null}
      <div>
        <Button type="button" aria-disabled={!dirty || uploading || pending} onClick={() => { if (dirty && !uploading && !pending) onSave(items.map((item) => item.mediaId)); }}>{pending ? t("catalog.gallery.saving") : t("catalog.gallery.save")}</Button>
      </div>
    </section>
  );
}
