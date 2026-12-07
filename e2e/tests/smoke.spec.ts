import { randomBytes, randomUUID } from "node:crypto";
import { expect, test, type Page } from "@playwright/test";
import { setupClerkTestingToken } from "@clerk/testing/playwright";
import { ApiError, call } from "../support/api";
import { ClerkSessions, createClerk } from "../support/clerkAdmin";
import { maskSecret } from "../support/mask";
import { API_URL, requiredEnv, shouldDeleteSuperadmin, suiteMode, uniqueGymCode } from "../support/env";

interface Provisioned {
  readonly user: { readonly id: string };
  readonly initialPassword: string;
}
interface Program {
  readonly id: string;
  readonly days: readonly { readonly exercises: readonly { readonly id: string }[] }[];
}
interface Progress {
  readonly state: string;
  readonly planned: number;
  readonly executed: number;
  readonly percent: number | null;
}

const mode = suiteMode();
test.skip(!mode.run, mode.run ? "" : mode.reason);

/** A password that satisfies Clerk (length, mixed classes) and has never appeared in a breach. */
const newPassword = () => {
  const password = `${randomBytes(18).toString("base64url")}aZ9!`;
  maskSecret(password);
  return password;
};
const day = (date: Date) => date.toISOString().slice(0, 10);
/** ISO weekday, Monday = 1. The gym is created in UTC so "today" is the same date for the suite and the backend. */
const isoWeekday = (date: Date) => date.getUTCDay() || 7;

/** Usernames this run may create, registered before anything is created so cleanup survives a timeout. */
const created: string[] = [];

test.afterAll(async () => {
  if (!mode.run || created.length === 0) return;
  const removed = await new ClerkSessions(createClerk()).deleteUsers(created);
  console.log(`Clerk cleanup: ${removed} of ${created.length} users removed`);
});

async function signIn(page: Page, gymCode: string, username: string, password: string): Promise<void> {
  await page.getByLabel("Gym code").fill(gymCode);
  await page.getByLabel("Username").fill(username);
  await page.getByLabel("Password", { exact: true }).fill(password);
  await page.getByRole("button", { name: "Sign in" }).click();
}

test("onboard a gym, admin signs in and creates a member, the member logs a workout, progress is visible", async ({ page }) => {
  test.setTimeout(240_000);
  const clerk = new ClerkSessions(createClerk());
  const superUsername = `platform_${requiredEnv("E2E_SUPERADMIN_USERNAME").toLowerCase()}`;
  const gymCode = uniqueGymCode();
  const adminUsername = `${gymCode}_admin`;
  const memberUsername = `${gymCode}_member`;
  maskSecret(requiredEnv("E2E_SUPERADMIN_PASSWORD"));
  created.push(adminUsername, memberUsername, ...(shouldDeleteSuperadmin() ? [superUsername] : []));
  const api = async <T>(as: string, method: string, path: string, body?: unknown, headers?: Record<string, string>) =>
    call<T>(API_URL, method, path, { token: await clerk.token(as), body, headers });

  {
    // 1. The superadmin onboards a gym and its admin (the platform UI is covered by the web unit tests).
    try {
      await api(superUsername, "GET", "/platform/dashboard");
    } catch (error) {
      // A freshly bootstrapped superadmin must change the initial password first; the backend then revokes its sessions.
      if (!(error instanceof ApiError) || error.code !== "PASSWORD_CHANGE_REQUIRED") throw error;
      await api(superUsername, "POST", "/me/password", { currentPassword: requiredEnv("E2E_SUPERADMIN_PASSWORD"), newPassword: newPassword() });
      clerk.forget(superUsername);
    }
    const validUntil = day(new Date(Date.now() + 30 * 86_400_000));
    const gym = await api<{ id: string }>(superUsername, "POST", "/platform/gyms", { code: gymCode, name: `E2E ${gymCode}`, language: "en", timezone: "UTC", validUntil });
    const admin = await api<Provisioned>(superUsername, "POST", `/platform/gyms/${gym.id}/admins`, { username: "admin", displayName: "E2E Admin" }, { "Idempotency-Key": randomUUID() });
    maskSecret(admin.initialPassword);

    // 2. The gym admin signs in on the web, must change the generated password, then signs in again.
    await setupClerkTestingToken({ page });
    await page.goto("/");
    await signIn(page, gymCode, "admin", admin.initialPassword);
    await expect(page.getByRole("heading", { name: "Choose a new password" })).toBeVisible();
    const adminPassword = newPassword();
    await page.getByLabel("Current password").fill(admin.initialPassword);
    await page.getByLabel("New password", { exact: true }).fill(adminPassword);
    await page.getByRole("button", { name: "Change password" }).click();
    await expect(page.getByRole("status")).toContainText("Your password was changed");
    clerk.forget(adminUsername);
    await signIn(page, gymCode, "admin", adminPassword);
    await expect(page.getByRole("link", { name: "Members" })).toBeVisible();

    // 3. The admin creates a member from the Members page; the generated password is shown once.
    await page.getByRole("button", { name: "New member" }).click();
    const dialog = page.getByRole("dialog");
    await dialog.getByLabel("Username").fill("member");
    await dialog.getByLabel("Display name").fill("E2E Member");
    await dialog.getByLabel("Membership valid until").fill(validUntil);
    await dialog.getByRole("button", { name: "Create", exact: true }).click();
    const memberInitialPassword = (await dialog.locator("code").textContent())?.trim() ?? "";
    maskSecret(memberInitialPassword);
    expect(memberInitialPassword.length).toBeGreaterThanOrEqual(12);
    await dialog.getByRole("button", { name: "I've saved it" }).click();
    await expect(page.getByText("E2E Member").first()).toBeVisible();

    // 4. The member side is Android in production: here it is the same API with a member session token.
    const memberId = (await api<{ id: string }>(memberUsername, "GET", "/me")).id;
    await api(memberUsername, "POST", "/me/password", { currentPassword: memberInitialPassword, newPassword: newPassword() });
    clerk.forget(memberUsername);

    const today = new Date();
    const exercise = await api<{ id: string }>(adminUsername, "POST", "/exercises", { name: "E2E Squat", muscleGroup: "quadriceps", equipment: "barbell" });
    const program = await api<Program>(adminUsername, "POST", `/members/${memberId}/programs`, {
      name: "E2E Plan",
      daysPerWeek: 1,
      days: [{ weekday: isoWeekday(today), label: "Legs", exercises: [{ exerciseId: exercise.id, sets: 3, reps: 10 }] }],
    });
    const plannedExercise = program.days[0]?.exercises[0];
    if (!plannedExercise) throw new Error("The created program has no exercise");
    await api(memberUsername, "PUT", `/members/${memberId}/active-program`, { programId: program.id });
    await api(memberUsername, "PUT", `/members/${memberId}/workouts/${day(today)}/exercises/${plannedExercise.id}`);

    // 5. Progress is visible to the gym admin; the web shows the member's assigned program.
    const progress = await api<Progress>(adminUsername, "GET", `/members/${memberId}/progress?period=WEEK`);
    expect(progress).toMatchObject({ state: "OK", planned: 1, executed: 1, percent: 100 });
    await page.goto(`/admin/members/${memberId}`);
    await expect(page.getByText("E2E Plan")).toBeVisible();
  }
});
