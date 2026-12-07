import { useCallback, useEffect, useRef, useState } from "react";
import { errorCodeOf } from "../api/apiErrors";
import { completeMediaUpload, createMediaUpload } from "../api/generated/media/media";
import { ApiError } from "../api/mutator";
import { validateMediaFile, type UploadPurpose } from "./mediaRules";

export type UploadStatus = "idle" | "uploading" | "done" | "error";

/** The PUT to storage failed (rejected, or the connection dropped). */
class StorageError extends Error {}

/** Headers the browser sets itself and refuses to take from script. */
const BROWSER_CONTROLLED = new Set(["content-length", "host"]);

/**
 * PUTs `file` to the signed URL with XMLHttpRequest rather than `fetch`: `fetch` exposes no upload progress.
 * It deliberately bypasses the API client: storage must never receive our bearer token.
 */
function putFile(url: string, file: File, headers: Readonly<Record<string, string>>, onProgress: (percent: number) => void, signal: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal.aborted) {
      reject(new DOMException("Upload aborted", "AbortError"));
      return;
    }
    const request = new XMLHttpRequest();
    const onAbort = () => request.abort();
    signal.addEventListener("abort", onAbort, { once: true });
    const settle = (action: () => void) => {
      signal.removeEventListener("abort", onAbort);
      action();
    };
    request.open("PUT", url);
    for (const [name, value] of Object.entries(headers)) {
      if (!BROWSER_CONTROLLED.has(name.toLowerCase())) request.setRequestHeader(name, value);
    }
    request.upload.onprogress = (event) => {
      if (event.lengthComputable) onProgress(Math.min(99, Math.floor((event.loaded / event.total) * 100)));
    };
    request.onload = () => settle(() => (request.status >= 200 && request.status < 300 ? resolve() : reject(new StorageError())));
    request.onerror = () => settle(() => reject(new StorageError()));
    request.onabort = () => settle(() => reject(new DOMException("Upload aborted", "AbortError")));
    request.send(file);
  });
}

/** Translation key (under `media.errors` or `errors`) for a failure of the announce, upload or completion step. */
function keyOf(error: unknown, step: "create" | "complete"): string {
  if (error instanceof StorageError) return "media.errors.putFailed";
  const status = error instanceof ApiError ? error.status : 0;
  if (step === "create" && (status === 429 || errorCodeOf(error) === "TOO_MANY_PENDING_UPLOADS")) return "media.errors.tooManyPending";
  if (step === "complete" && status === 409) return "media.errors.notUploaded";
  if (step === "complete" && status === 400) return "media.errors.mismatch";
  return `errors.${errorCodeOf(error) ?? "UNKNOWN"}`;
}

/**
 * Uploads a file through the media flow: announce (`createMediaUpload`), PUT to the signed URL, then verify
 * (`completeMediaUpload`). `upload` resolves with the media id, or null when it failed (see `errorKey`) or was aborted;
 * an upload in flight is aborted when the component unmounts. Signed URLs are never logged.
 */
export function useMediaUpload() {
  const [status, setStatus] = useState<UploadStatus>("idle");
  const [percent, setPercent] = useState(0);
  const [errorKey, setErrorKey] = useState<string | null>(null);
  const controller = useRef<AbortController | null>(null);

  useEffect(() => () => controller.current?.abort(), []);

  const upload = useCallback(async (file: File, purpose: UploadPurpose): Promise<string | null> => {
    controller.current?.abort();
    const problem = validateMediaFile(purpose, file);
    if (problem) {
      setStatus("error");
      setErrorKey(`media.errors.${problem}`);
      return null;
    }
    const abort = new AbortController();
    controller.current = abort;
    setStatus("uploading");
    setPercent(0);
    setErrorKey(null);
    let step: "create" | "complete" = "create";
    try {
      const target = await createMediaUpload({ purpose, contentType: file.type, sizeBytes: file.size });
      if (abort.signal.aborted) return null;
      await putFile(target.uploadUrl, file, target.headers, setPercent, abort.signal);
      if (abort.signal.aborted) return null;
      step = "complete";
      const media = await completeMediaUpload(target.id);
      if (abort.signal.aborted) return null;
      setPercent(100);
      setStatus("done");
      return media.id;
    } catch (error) {
      // An aborted upload (unmounted or superseded) must not report anything, not even its failure.
      if (abort.signal.aborted || (error instanceof DOMException && error.name === "AbortError")) return null;
      setStatus("error");
      setErrorKey(keyOf(error, error instanceof StorageError ? "create" : step));
      return null;
    }
  }, []);

  return { upload, status, percent, errorKey };
}
