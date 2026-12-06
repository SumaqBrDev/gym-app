import type { Gym, GymLanguage, UpdateGymRequest } from "../../shared/api/generated/model";

export const GYM_CODE_PATTERN = /^[a-z0-9]{3,20}$/;
export const RESERVED_GYM_CODE = "platform";
export const GYM_LANGUAGES: readonly GymLanguage[] = ["es", "en", "pt-BR"];
const MAX_NAME_LENGTH = 100;

export interface GymFormValues {
  code: string;
  name: string;
  language: GymLanguage;
  timezone: string;
  validUntil: string;
}

/** Suffix of the `platform.gyms.form.errors.*` translation keys. */
export type GymFormErrorKey = "codeInvalid" | "codeReserved" | "nameRequired" | "nameTooLong" | "timezoneRequired" | "validUntilRequired";
export type GymFormErrors = Partial<Record<keyof GymFormValues, GymFormErrorKey>>;

/** The backend trims and lowercases the code; the form does the same before checking and sending it. */
export function normalizeGymCode(code: string): string {
  return code.trim().toLowerCase();
}

/** Client-side checks that mirror the contract; the backend stays the authority. */
export function validateGymForm(values: GymFormValues, { includeCode }: { includeCode: boolean }): GymFormErrors {
  const errors: GymFormErrors = {};
  const code = normalizeGymCode(values.code);
  const name = values.name.trim();

  if (includeCode) {
    if (code === RESERVED_GYM_CODE) errors.code = "codeReserved";
    else if (!GYM_CODE_PATTERN.test(code)) errors.code = "codeInvalid";
  }
  if (name === "") errors.name = "nameRequired";
  else if (name.length > MAX_NAME_LENGTH) errors.name = "nameTooLong";
  if (values.timezone === "") errors.timezone = "timezoneRequired";
  if (values.validUntil === "") errors.validUntil = "validUntilRequired";
  return errors;
}

/** PATCH body with only the editable fields that differ from `original` (never `code` or `status`). */
export function buildGymPatch(original: Pick<Gym, "name" | "language" | "timezone" | "validUntil">, values: GymFormValues): UpdateGymRequest {
  const patch: UpdateGymRequest = {};
  const name = values.name.trim();
  if (name !== original.name) patch.name = name;
  if (values.language !== original.language) patch.language = values.language;
  if (values.timezone !== original.timezone) patch.timezone = values.timezone;
  if (values.validUntil !== original.validUntil) patch.validUntil = values.validUntil;
  return patch;
}

/** Field-by-field equality where the name is compared trimmed, mirroring what is actually sent. */
export function sameGymValues(a: GymFormValues, b: GymFormValues): boolean {
  return (Object.keys(a) as (keyof GymFormValues)[]).every((key) => (key === "name" ? a.name.trim() === b.name.trim() : a[key] === b[key]));
}

/** Sorted IANA zones from the runtime; `current` stays selectable even if the runtime does not list it. */
export function listTimeZones(current?: string): string[] {
  const zones = Intl.supportedValuesOf("timeZone");
  return current && !zones.includes(current) ? [...zones, current].sort() : zones;
}
