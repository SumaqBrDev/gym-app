import { clerkSetup } from "@clerk/testing/playwright";
import { missingEnv } from "./env";

/** Fetches the Clerk testing token once per run. Without the secrets the live flow is skipped, so there is nothing to set up. */
export default async function globalSetup(): Promise<void> {
  if (missingEnv().length > 0) return;
  await clerkSetup();
}
