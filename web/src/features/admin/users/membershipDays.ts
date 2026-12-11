export const MIN_DAY = "2000-01-01";
export const MAX_DAY = "2100-12-31";
const DAY_PATTERN = /^\d{4}-\d{2}-\d{2}$/;

function format(year: number, monthIndex: number, day: number): string {
  return `${year}-${String(monthIndex + 1).padStart(2, "0")}-${String(day).padStart(2, "0")}`;
}

/** Today as `YYYY-MM-DD` in the given IANA time zone (the gym's); the browser's zone when none is given. */
export function todayInZone(timeZone?: string, now: Date = new Date()): string {
  // The en-CA locale formats a date as YYYY-MM-DD.
  return new Intl.DateTimeFormat("en-CA", { timeZone, year: "numeric", month: "2-digit", day: "2-digit" }).format(now);
}

/** The same day one month after today in the given time zone, clamped to the last day of a shorter month. */
export function oneMonthAfter(timeZone?: string, now: Date = new Date()): string {
  const [year, month, day] = todayInZone(timeZone, now).split("-").map(Number) as [number, number, number];
  const lastDayOfNextMonth = new Date(Date.UTC(year, month + 1, 0)).getUTCDate();
  const next = new Date(Date.UTC(year, month, Math.min(day, lastDayOfNextMonth)));
  return format(next.getUTCFullYear(), next.getUTCMonth(), next.getUTCDate());
}

/** A real calendar day inside the range the API accepts (2000-01-01 to 2100-12-31). */
export function isValidDay(day: string): boolean {
  if (!DAY_PATTERN.test(day) || day < MIN_DAY || day > MAX_DAY) return false;
  const [year, month, date] = day.split("-").map(Number) as [number, number, number];
  const parsed = new Date(Date.UTC(year, month - 1, date));
  return parsed.getUTCFullYear() === year && parsed.getUTCMonth() === month - 1 && parsed.getUTCDate() === date;
}
