/** Purposes the web app uploads for; the backend also knows member purposes (progress photo, avatar). */
export type UploadPurpose = "GYM_LOGO" | "EXERCISE_MEDIA";

export type MediaFileProblem = "empty" | "badType" | "tooLarge";

const MIB = 1024 * 1024;
const PHOTO_TYPES = ["image/jpeg", "image/png", "image/webp"];

/** Content types each purpose accepts, mirroring the backend `MediaRules` (the server stays the authority). */
export const ACCEPTED_TYPES: Readonly<Record<UploadPurpose, readonly string[]>> = {
  GYM_LOGO: PHOTO_TYPES,
  EXERCISE_MEDIA: [...PHOTO_TYPES, "image/gif", "video/mp4"],
};

/** Largest size in bytes for a type under a purpose, or null when the type is not accepted. */
export function maxSizeOf(purpose: UploadPurpose, contentType: string): number | null {
  if (!ACCEPTED_TYPES[purpose].includes(contentType)) return null;
  if (purpose === "GYM_LOGO") return 2 * MIB;
  return contentType === "video/mp4" ? 50 * MIB : 5 * MIB;
}

/** Client-side check before announcing an upload; null means the file looks acceptable. */
export function validateMediaFile(purpose: UploadPurpose, file: File): MediaFileProblem | null {
  const max = maxSizeOf(purpose, file.type);
  if (max === null) return "badType";
  if (file.size === 0) return "empty";
  return file.size > max ? "tooLarge" : null;
}
