import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { expect, it } from "vitest";
import { ALREADY_DELETED_IN_PROVIDER } from "./deleteConflict";

it("matches the detail the backend sends when the identity provider already deleted the account", () => {
  const source = readFileSync(resolve(process.cwd(), "../backend/src/main/kotlin/com/stratai/gym/saas/identity/application/UserLifecycleUseCase.kt"), "utf8");

  expect(source).toContain(`ManageUserException.Conflict("The account is ${ALREADY_DELETED_IN_PROVIDER};`);
});
