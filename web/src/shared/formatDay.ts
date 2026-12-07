/** Formats a calendar day (`YYYY-MM-DD`) for display only; the backend owns every expiry decision. */
export function formatDay(day: string, language: string): string {
  return new Intl.DateTimeFormat(language, { dateStyle: "medium", timeZone: "UTC" }).format(new Date(`${day}T00:00:00Z`));
}
