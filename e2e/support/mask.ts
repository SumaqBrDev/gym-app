/**
 * Asks GitHub Actions to hide a runtime-generated secret in every later log line. Call it the moment a password is
 * obtained. Outside Actions it does nothing.
 */
export function maskSecret(value: string, env: Readonly<Record<string, string | undefined>> = process.env, write: (line: string) => void = console.log): void {
  if (env.GITHUB_ACTIONS === "true" && value) write(`::add-mask::${value}`);
}
