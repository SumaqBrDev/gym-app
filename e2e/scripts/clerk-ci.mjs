// CI helpers that must not need the TypeScript sources. Both refuse anything but a Clerk development instance.
//   node scripts/clerk-ci.mjs frontend-api            prints the frontend API host of CLERK_PUBLISHABLE_KEY
//   node scripts/clerk-ci.mjs delete-user <username>  deletes that exact Clerk username, if it exists
import { createClerkClient } from "@clerk/backend";

const [command, username] = process.argv.slice(2);
const secretKey = process.env.CLERK_SECRET_KEY ?? "";
const publishableKey = process.env.CLERK_PUBLISHABLE_KEY ?? "";

// The frontend API host comes from the public key alone; everything that calls Clerk needs both development keys.
const needsSecret = command !== "frontend-api";
if (!publishableKey.startsWith("pk_test_") || (needsSecret && !secretKey.startsWith("sk_test_"))) {
  console.error("Refusing to run: only a Clerk development instance (sk_test_ and pk_test_ keys) is allowed");
  process.exit(1);
}

if (command === "frontend-api") {
  const host = Buffer.from(publishableKey.slice("pk_test_".length), "base64").toString("utf8");
  if (!host.endsWith("$") || host.length < 2) {
    console.error("The publishable key does not encode a frontend API host");
    process.exit(1);
  }
  console.log(host.slice(0, -1));
} else if (command === "delete-user" && username) {
  const clerk = createClerkClient({ secretKey, publishableKey });
  try {
    const user = (await clerk.users.getUserList({ username: [username] })).data[0];
    if (user) await clerk.users.deleteUser(user.id);
    console.log(user ? `Deleted ${username}` : `${username} does not exist`);
  } catch (error) {
    console.warn(`Could not delete ${username} (status ${error?.status ?? "unknown"})`);
    process.exit(1);
  }
} else {
  console.error("Usage: clerk-ci.mjs frontend-api | delete-user <username>");
  process.exit(2);
}
