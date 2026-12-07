/** ISO weekdays in the order the UI shows them: Monday (1) first, Sunday (7) last. */
export const WEEKDAYS: readonly number[] = [1, 2, 3, 4, 5, 6, 7];

/** Translation key of an ISO weekday's name. */
export const weekdayKey = (weekday: number): string => `admin.programs.weekday.${weekday}`;
