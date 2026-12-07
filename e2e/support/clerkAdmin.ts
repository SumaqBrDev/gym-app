import { createClerkClient, type ClerkClient } from "@clerk/backend";
import { assertDevelopmentInstance, requiredEnv } from "./env";

/** Backend API client of the Clerk development instance named by the environment. */
export function createClerk(): ClerkClient {
  assertDevelopmentInstance();
  return createClerkClient({ secretKey: requiredEnv("CLERK_SECRET_KEY"), publishableKey: requiredEnv("CLERK_PUBLISHABLE_KEY") });
}

/**
 * Session tokens for existing users without typing their password (the member side is Android in production, so
 * the suite acts as the app would: with a Clerk session token). Sessions are created through the Backend API,
 * which only a development instance allows.
 */
export class ClerkSessions {
  private readonly sessionIds = new Map<string, string>();

  constructor(private readonly clerk: ClerkClient) {}

  /** A fresh short-lived JWT for the Clerk user with this username. */
  async token(username: string): Promise<string> {
    let sessionId = this.sessionIds.get(username);
    if (!sessionId) {
      const user = await this.find(username);
      if (!user) throw new Error(`No Clerk user ${username}`);
      sessionId = (await this.clerk.sessions.createSession({ userId: user })).id;
      this.sessionIds.set(username, sessionId);
    }
    const { jwt } = await this.clerk.sessions.getToken(sessionId);
    return jwt;
  }

  /** Drops the cached session: the backend revokes every session after a password change. */
  forget(username: string): void {
    this.sessionIds.delete(username);
  }

  /**
   * Deletes the users with these usernames; a user that does not exist is fine. Every other failure is reported as a
   * warning with the username and HTTP status only, so a rejected deletion is never silent and never leaks a secret.
   */
  async deleteUsers(usernames: readonly string[]): Promise<number> {
    const results = await Promise.allSettled(
      usernames.map(async (username) => {
        const id = await this.find(username);
        if (id) await this.clerk.users.deleteUser(id);
        return id !== undefined;
      }),
    );
    results.forEach((result, index) => {
      if (result.status !== "rejected") return;
      const status = typeof result.reason === "object" && result.reason !== null && "status" in result.reason ? String(result.reason.status) : "unknown";
      console.warn(`Clerk cleanup: could not delete ${usernames[index]} (status ${status})`);
    });
    return results.filter((result) => result.status === "fulfilled" && result.value).length;
  }

  private async find(username: string): Promise<string | undefined> {
    return (await this.clerk.users.getUserList({ username: [username] })).data[0]?.id;
  }
}
