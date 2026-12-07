# End-to-end smoke (Playwright)

One flow against the real stack and a Clerk **development** instance: a superadmin onboards a gym, its admin signs in on
the web (forced password change included) and creates a member, the member logs a workout, and the admin sees the progress.

The member side is Android in production. The suite does what the app does: it calls the same API with a Clerk session
token for the member (created through the Clerk Backend API, which only a development instance allows). The superadmin
steps use the API too; the web admin steps (sign in, password change, create member, program visible) go through the
browser with Clerk testing tokens (`@clerk/testing`). The web admin has no progress view yet, so progress is asserted on
`GET /members/{id}/progress` as the gym admin.

Without the secrets below the live test **skips** with the list of missing variables, and the configuration tests still run.

## Variables

| Variable | Needed for |
|----------|-----------|
| `CLERK_SECRET_KEY` | Clerk **development** instance secret key (testing token, sessions, cleanup) |
| `CLERK_PUBLISHABLE_KEY` | Publishable key of the same instance (also given to the web as `VITE_CLERK_PUBLISHABLE_KEY`) |
| `E2E_SUPERADMIN_USERNAME` | Username of an existing superadmin, without the `platform_` prefix |
| `E2E_SUPERADMIN_PASSWORD` | Its current password (the initial one is fine: the suite changes it when the backend demands it) |
| `E2E_DELETE_SUPERADMIN` | Optional. `true` also deletes the superadmin from Clerk at the end (CI sets it; its user is throwaway) |
| `E2E_WEB_URL`, `E2E_API_URL` | Optional. Default `http://localhost:5173` and `http://localhost:8080` |

The backend and Docker Compose read their own variables from the environment: `DB_OWNER_USER`, `DB_OWNER_PASSWORD`,
`DB_APP_PASSWORD`, `S3_ACCESS_KEY`, `S3_SECRET_KEY`, `S3_ENDPOINT` (`http://localhost:8333`) and `S3_BUCKET`.
`CLERK_FRONTEND_API` and `CLERK_ALLOWED_PARTIES` are derived by the config.

## Run it

```bash
docker compose -f ../infra/docker-compose.yml up -d --wait   # postgres + SeaweedFS
(cd ../web && npm ci)                                        # once
npm ci && npx playwright install chromium                    # once
npm test                                                     # starts the backend and the web dev server
docker compose -f ../infra/docker-compose.yml down
```

Each run creates a gym with a unique code (`e2e` + timestamp, within the 3 to 20 character limit) and deletes the Clerk
users it created (admin and member) at the end. The gym rows stay in the throwaway database.

## Superadmin for a fresh database

```bash
cd ../backend
SUPERADMIN_BOOTSTRAP_USERNAME=e2e1 SUPERADMIN_BOOTSTRAP_DISPLAY_NAME="E2E Superadmin" ./gradlew bootRun --args=--bootstrap-superadmin
```

It prints the initial password once. Use `e2e1` and that password as the two `E2E_SUPERADMIN_*` variables.

## CI

`.github/workflows/e2e.yml` runs the suite on pull requests that touch the stack and on demand. It needs two repository secrets,
`E2E_CLERK_SECRET_KEY` and `E2E_CLERK_PUBLISHABLE_KEY`, which must be a Clerk **development** instance (`sk_test_` and
`pk_test_`): the suite refuses anything else, in the workflow and in the code. Without both secrets, and on fork pull requests
(which never get secrets), the job passes without running anything. With them, a misconfigured run fails instead of skipping,
and a step checks the JSON report to prove the smoke ran and passed.

- The Clerk secrets reach only the steps that call Clerk; install scripts are off (`npm ci --ignore-scripts`).
- A throwaway superadmin is bootstrapped (its password goes to a file and is masked, never logged) and deleted from Clerk at the end by exact username. Passwords created at runtime are masked with `::add-mask::`.
- There is no HTML report or trace in CI: both record request bodies, passwords included.
