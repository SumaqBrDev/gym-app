/** Roles a gym admin manages from the web: the backend never lists or creates admins here. */
export type ManagedRole = "MEMBER" | "TRAINER";

/** URL segment of each role under `/admin`. */
export const ROUTE_OF: Record<ManagedRole, "members" | "trainers"> = { MEMBER: "members", TRAINER: "trainers" };
