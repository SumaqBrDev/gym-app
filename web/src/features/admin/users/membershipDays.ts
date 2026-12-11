export const MIN_DAY = "2000-01-01";
export const MAX_DAY = "2100-12-31";
const DAY_PATTERN = /^\d{4}-\d{2}-\d{2}$/;

function format(year: number, monthIndex: number, day: number): string {
  return `${year}-${String(monthIndex + 1).padStart(2, "0")}-${String(day).padStart(2, "0")}`;
}

/** Today as `YYYY-MM-DD` in the browser's calendar; only used for a heads-up, the backend decides expiry. */
export function todayLocal(now: Date = new Date()): string {
  return format(now.getFullYear(), now.getMonth(), now.getDate());
}

/** The same day one month later in the browser's calendar, clamped to the last day of a shorter month. */
export function oneMonthAfter(now: Date = new Date()): string {
  const lastDayOfNextMonth = new Date(now.getFullYear(), now.getMonth() + 2, 0);
  const next = new Date(now.getFullYear(), now.getMonth() + 1, Math.min(now.getDate(), lastDayOfNextMonth.getDate()));
  return format(next.getFullYear(), next.getMonth(), next.getDate());
}

/** A well-formed day inside the range the API accepts (2000-01-01 to 2100-12-31). */
export function isValidDay(day: string): boolean {
  return DAY_PATTERN.test(day) && day >= MIN_DAY && day <= MAX_DAY;
}
