# Production deploy (single Ubuntu VM)

Stack on the VM (`infra/compose.prod.yml`): `postgres` (16, private), `backend` (Spring Boot, private) and `caddy`
(TLS and reverse proxy for the API only). The **web app is hosted on Netlify**, not on the VM (section 4), and object
storage is **Cloudflare R2**. Only ports 80/443 are published.

```
browser --https--> Netlify (static web, SPA fallback, CSP)
                       |  fetch (CORS, Bearer token)
browser / Android --https--> caddy --> {API_DOMAIN}  reverse proxy -> backend:8080 -> postgres:5432
                                                                       \-> Clerk, R2 (outbound)
browser --presigned PUT/GET--> R2
```

## URL layout: API on its own host

The API lives on `https://{API_DOMAIN}` (for example `api.example.com`), the web app on its Netlify origin
(`https://gym-master-app-sumaq.netlify.app`).
A `/api` prefix on one host was rejected: the backend has no path prefix, the generated clients address operations by
absolute path (`/me`, `/platform/gyms`), and Retrofit discards a path in the base URL for such paths, so the Android
app would call `https://host/me`. Consequences:

- The web bundle is built by Netlify with `VITE_API_BASE_URL=https://{API_DOMAIN}` (a Netlify environment variable).
- The browser calls the API cross-origin, so `CLERK_ALLOWED_PARTIES` **must contain the Netlify origin**
  (`https://gym-master-app-sumaq.netlify.app`): the same list drives the backend CORS allow-list and the token `azp` check.
- Android release builds use `-PapiBaseUrl=https://{API_DOMAIN}/` (trailing slash required).

## 1. Prepare the VM

DNS: an `A` record for `{API_DOMAIN}` pointing at the VM (and `AAAA` if it has IPv6). Caddy obtains and renews the
certificate by itself once it resolves; ports 80 and 443 must be reachable from the internet. The web hostname is
Netlify's, no record is needed for it unless you add a custom domain there.

Docker Engine and the compose plugin (official repository):

```bash
sudo apt-get update && sudo apt-get install -y ca-certificates curl git
sudo install -m 0755 -d /etc/apt/keyrings
sudo curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu $(. /etc/os-release && echo "$VERSION_CODENAME") stable" \
  | sudo tee /etc/apt/sources.list.d/docker.list > /dev/null
sudo apt-get update && sudo apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
docker compose version
```

Firewall: only 22 (or none, see Tailscale), 80, 443 (TCP) and 443 (UDP, HTTP/3).

```bash
sudo ufw default deny incoming && sudo ufw default allow outgoing
sudo ufw allow 80/tcp && sudo ufw allow 443/tcp && sudo ufw allow 443/udp
sudo ufw allow OpenSSH   # skip when SSH goes through Tailscale only
sudo ufw enable
```

Docker publishes ports through its own iptables rules, which bypass ufw. That is why the compose file publishes only
Caddy's ports and keeps `postgres` and `backend` on the internal network: never add `ports:` to them.

Optional, recommended: administer the VM over Tailscale and close public SSH.

```bash
curl -fsSL https://tailscale.com/install.sh | sh && sudo tailscale up --ssh
sudo ufw delete allow OpenSSH   # once you reach the VM through the tailnet
```

## 2. Configuration

```bash
git clone <repository> gym-app && cd gym-app
cp infra/.env.example infra/.env.prod && chmod 600 infra/.env.prod   # then edit; never commit it
```

`infra/.env.example` is the starting point and may not list everything: `infra/.env.prod` must define **every
variable marked "yes" below**, whether or not the template has it. Compose refuses to start when a required one is
unset or empty, but it accepts any non-empty value, so **every `change-me...` placeholder inherited from the template
must be replaced** by a real value.

Generate secrets (passwords, the superuser and owner credentials, `DB_APP_PASSWORD`) with:

```bash
openssl rand -hex 32
```

Secrets must use only `[A-Za-z0-9_-]`, which hex satisfies. Compose interpolates the env file, so a `$` (expanded as
a variable) or a `#` (starts a comment) inside a value is silently mangled, and quotes or backslashes are fragile.
This applies to `POSTGRES_SUPERUSER_PASSWORD`, `DB_OWNER_PASSWORD` and `DB_APP_PASSWORD`; provider-issued values
(Clerk and R2 keys) are plain alphanumerics already.

| Variable | Required | Purpose |
|----------|----------|---------|
| `API_DOMAIN` | yes | Host of the API, for example `api.example.com` |
| `POSTGRES_DB` | no (`gym`) | Database name |
| `POSTGRES_SUPERUSER_PASSWORD` | yes | Password of the `postgres` bootstrap superuser; only the database container uses it |
| `DB_OWNER_USER` | yes | Migration owner, created by `infra/postgres/init-roles.sh` (LOGIN, CREATEROLE, not superuser); Flyway runs as it |
| `DB_OWNER_PASSWORD` | yes | Its password |
| `DB_APP_PASSWORD` | yes | Password of the runtime role `gym_app` (name fixed by migration V1, not configurable here; subject to row level security). The backend applies it after every migration run (see below) |
| `DB_APP_PASSWORD_FORMAT` | no (`scram-verifier`) | How the backend sends the `gym_app` password: `scram-verifier` or `plaintext`; anything else fails startup. `plaintext` is only for Neon (see below) |
| `S3_ENDPOINT` | yes | R2 S3 API endpoint, `https://<account-id>.r2.cloudflarestorage.com` |
| `S3_BUCKET` | yes | R2 bucket name |
| `S3_ACCESS_KEY`, `S3_SECRET_KEY` | yes | R2 API token credentials scoped to that bucket |
| `S3_REGION` | no (`auto`) | `auto` for R2 |
| `CLERK_FRONTEND_API` | yes | Clerk Frontend API URL of the **production** instance, for example `https://clerk.example.com` (token issuer and JWKS base). The web build derives the same host from its publishable key for its CSP |
| `CLERK_ALLOWED_PARTIES` | yes | Comma-separated origins allowed in the token `azp` claim and by CORS: the Netlify origin, `https://gym-master-app-sumaq.netlify.app` (see section 4 for previews) |
| `CLERK_SECRET_KEY` | yes | `sk_live_...` of the production instance (Backend API: user provisioning) |
| `SUPERADMIN_BOOTSTRAP_USERNAME`, `SUPERADMIN_BOOTSTRAP_DISPLAY_NAME` | first run only | Read by the one-off bootstrap command; remove afterwards |

Android build properties (Gradle `-P...` or `~/.gradle/gradle.properties`, never on the VM): `apiBaseUrl`
(`https://{API_DOMAIN}/`), `clerkPublishableKey` (`pk_live_...`), `posthogApiKey`, `posthogHost` (default
`https://us.i.posthog.com`). See `android/README.md`.

### The `gym_app` password

Migration V1 creates `gym_app` without a password and no migration carries a secret. After every migration run the
backend sets the role's password from `DB_APP_PASSWORD` (the value it connects with), as a SCRAM-SHA-256 verifier:
the plaintext never reaches the server's statement log and nothing is written to the migration history or the
application log. It is idempotent, so **rotating the password is: change `DB_APP_PASSWORD`, then restart the
backend**. If `gym_app` was created by someone else (the migration owner cannot administer it) the backend logs a
warning and leaves its password alone.

#### Neon + Render

Neon refuses a client-side verifier (`ALTER ROLE ... PASSWORD` fails with `Neon only supports being given plaintext
passwords`), so on Neon set `DB_APP_PASSWORD_FORMAT=plaintext`. The backend then sends the secret itself, still
composed server-side with bound parameters, and Postgres stores it hashed as SCRAM-SHA-256 anyway
(`password_encryption=scram-sha-256`). Because the plaintext crosses the wire once per start, the connection must use
`sslmode=require` (`DB_URL=jdbc:postgresql://<host>/<db>?sslmode=require`), so it only travels over TLS. The backend
enforces this on the **client** side: in `plaintext` mode it reads the effective `sslmode` from the JDBC URL and only
sends the password when it is `require`, `verify-ca` or `verify-full` (or `ssl=true` without a weaker `sslmode`),
because then the driver refuses to connect without TLS. The server's own view (`pg_stat_ssl`) is deliberately not the
gate: Neon (like PgBouncer) terminates TLS at its proxy and talks to Postgres without it, so the server reports no TLS
for a session whose client connection is encrypted. It is only an extra accept path for direct TLS to Postgres. With no
`sslmode`, or `disable`, `allow` or `prefer`, and no server-side TLS, startup fails instead of leaking the password.
Set `sslmode` in the URL itself (not through other driver properties). Prefer `sslmode=verify-full`, which also authenticates
the server. Neon serves certificates from a public CA, and pgjdbc validates against the JDK default trust store when
no `sslrootcert` is given, so `verify-full` should need no extra files; this was reasoned from the driver and Neon
documentation, not exercised against Neon, so try it in a preview first and fall back to `require` if the handshake
fails. The same variable is passed by `compose.prod.yml` (default `scram-verifier`; an empty value fails startup with a
message).

Do not let statement logging record the password: in `plaintext` mode the `ALTER ROLE` statement carries it. Keep
`log_statement` at `none` (`ddl`, `mod` and `all` all log it), and keep `log_min_duration_statement`,
`log_min_error_statement` and `log_parameter_max_length` from capturing statement text (leave them at their defaults,
which do not log DDL).

- Use the **direct** (non-pooled) endpoint for both Flyway and the app. The app relies on transaction-scoped
  `set_config` (row level security) and JDBC prepared statements, neither of which is safe behind the pooled endpoint.
- Create the Neon project in `aws-us-east-1`, next to Render `virginia`.
- The role `gym_owner`, created with the Neon CLI, is a member of `neon_superuser` (so it has CREATEROLE and
  BYPASSRLS). That is acceptable: the runtime connects as `gym_app`, which stays subject to row level security.

## 3. First run

```bash
docker compose --env-file infra/.env.prod -f infra/compose.prod.yml up -d --build
docker compose --env-file infra/.env.prod -f infra/compose.prod.yml ps        # all services healthy
docker compose --env-file infra/.env.prod -f infra/compose.prod.yml logs backend | grep -i "Provisioned the login password"
```

Startup order is enforced by health checks: `postgres` healthy, then `backend` (it migrates the database as the
owner, sets the `gym_app` password, then serves; healthy when `/actuator/health` answers `UP`), then `caddy`. The
first start of the `postgres-data` volume runs `init-roles.sh`; changing `DB_OWNER_*` later does not re-run it.

Create the first superadmin once (prints the initial password to stdout, once; sign in as `platform_<username>`):

```bash
docker compose --env-file infra/.env.prod -f infra/compose.prod.yml run --rm --no-deps backend --bootstrap-superadmin
```

Set `SUPERADMIN_BOOTSTRAP_USERNAME` and `SUPERADMIN_BOOTSTRAP_DISPLAY_NAME` in `infra/.env.prod` for that command
only. Exit code 0 means created or already there; 2 means an earlier run is unsettled, retry later. Then remove both
variables and clear your terminal history of the password.

Checks: `curl https://{API_DOMAIN}/me` (401 problem JSON), and
`curl -i https://{API_DOMAIN}/actuator/health` (404: the health endpoint is internal to the VM).

## 4. Web on Netlify

The web app (`web/`) is a static Vite build hosted on Netlify. Site: **gym-master-app-sumaq**,
**https://gym-master-app-sumaq.netlify.app**, linked to the GitHub repository `SumaqBrDev/gym-app`. The build settings
are versioned in `web/netlify.toml` (base `web`, command `npm run build`, publish `dist`, `NODE_VERSION=22`, SPA
fallback `/*` to `/index.html` with status 200, HSTS, `X-Content-Type-Options`, `Referrer-Policy`,
`Permissions-Policy`, `X-Frame-Options`, immutable cache for `/assets/*`, `no-cache` for `index.html`).

The Content-Security-Policy depends on build-time values, so it is generated: the `postbuild` script
(`web/scripts/netlifyHeaders.mjs`) writes `dist/_headers` with the API origin from `VITE_API_BASE_URL` and the Clerk
Frontend API host decoded from `VITE_CLERK_PUBLISHABLE_KEY`. In a production context (`CONTEXT=production`) the build
**fails** when either variable is missing or malformed, so a misconfigured site never ships a policy that blocks the
API or Clerk.

Environment variables (Netlify: Site configuration > Environment variables):

| Variable | Value | Notes |
|----------|-------|-------|
| `VITE_API_BASE_URL` | `https://{API_DOMAIN}` | Required. Baked into the bundle and the CSP |
| `VITE_CLERK_PUBLISHABLE_KEY` | `pk_live_...` for production | Required, not a secret. Scope a `pk_test_...` key to Deploy Previews if previews should use the Clerk development instance |
| `VITE_R2_HOST` | `<account>.r2.cloudflarestorage.com` | Optional. When set, the CSP allows that exact R2 host instead of the `*.r2.cloudflarestorage.com` wildcard. Must be the exact host, nothing else is accepted |
| `NODE_VERSION` | `22` | Also set in `netlify.toml` |

`VITE_API_BASE_URL` must be a plain origin (scheme, host, optional port; no credentials or path characters that could
alter the policy) and, in production, `https`. A missing `/assets/*` file answers 404 rather than the shell.

Contexts:

- **Production** deploys build from the `main` branch. The first production build therefore happens when this change
  chain is merged into `main`; until then only deploy previews exist.
- **Deploy previews** build every pull request (`CONTEXT=deploy-preview`) on a `deploy-preview-N--gym-master-app-sumaq.netlify.app`
  origin. A missing variable only warns there and the CSP omits that source, but the app itself needs both values to
  work.

Preview deploys reach the production API **only if their origin is allowed**. The backend admits exactly the origins in
`CLERK_ALLOWED_PARTIES`, so choose one:

- **Recommended:** set `CLERK_ALLOWED_PARTIES=https://gym-master-app-sumaq.netlify.app` (the exact production origin
  only). Previews then cannot call the production API: they are for visual review.
- If a preview must exercise the API, list its exact URL as an extra comma-separated entry
  (`https://deploy-preview-12--gym-master-app-sumaq.netlify.app`) and remove it when the PR closes.

Do not use wildcards: they would let any deploy preview, including one built from an untrusted pull request, call the
production API with a signed-in user's token.

After changing `CLERK_ALLOWED_PARTIES` restart the backend (`docker compose ... up -d backend`). Changing a Netlify
variable needs a new deploy (Deploys > Trigger deploy), because the values are baked in at build time.

## 5. Clerk production instance

Create the production instance (not a copy of the development one: users do not carry over) and, in the dashboard:

- **Domains**: add the production domain and create the DNS records Clerk lists (Frontend API CNAME such as
  `clerk.<domain>`, account portal, mail). `CLERK_FRONTEND_API` is the resulting `https://clerk.<domain>`.
- **API keys**: `pk_live_...` goes to the Netlify `VITE_CLERK_PUBLISHABLE_KEY` and the Android `clerkPublishableKey` (release builds
  refuse `pk_test_`); `sk_live_...` goes to `CLERK_SECRET_KEY`.
- **User & authentication**: username + password only. Turn off email, phone, social connections, passkeys and every
  MFA method: accounts are created by gym admins without an email.
- **Client Trust / new-device verification: OFF.** It would demand an email or phone code that these users cannot
  receive, locking them out on every new device.
- **Allowed parties**: `CLERK_ALLOWED_PARTIES=https://gym-master-app-sumaq.netlify.app`. A token without an `azp` claim (Clerk omits it for some
  token types, possibly native clients) passes; one that carries it must be in the list. If Android sign-ins fail with
  an `azp` error on the production instance, add the origin named in the error.
- **Sessions**: keep the defaults; the backend validates issuer, signature, expiry and `azp` itself.

### Clerk instance settings checklist

Clerk answers 422 `form_data_missing` (`meta.param_names`, for example `email_address`) when the instance requires more than
the platform sends. The backend reports it as a server-side misconfiguration, logs "Clerk instance requires fields the
platform does not send: ..." at ERROR and answers 503; the superadmin bootstrap prints the same message. Check on every
instance (development and production), under User & authentication:

- [ ] **Username**: on and required (sign-in identifier).
- [ ] **Email address** and **Phone number**: not required (or off).
- [ ] **Password**: on.
- [ ] **Maximum username length**: at least 51 (the longest login is `{gymCode}_{username}`, 20 + 1 + 30).

### Username length (Clerk username rules)

The login username is `{gymCode}_{username}` for gym users and `platform_{username}` for the superadmin. From the code:

| Part | Rule (source) | Length |
|------|---------------|--------|
| gym code | `^[a-z0-9]{3,20}$` (`GymCode.kt`, `gym_code_format` in V1); `platform` is reserved | 3-20 |
| username | `^[a-z0-9][a-z0-9-]{1,28}[a-z0-9]$` (`Username.kt`, `app_user_username_format` since V15) | 3-30 |
| `_` separator | | 1 |
| **gym user login** | | **7 to 51** |
| `platform_` + username | | 12 to 39 |

The longest login is **51** characters (20 + 1 + 30). The "up to 47" in `design.md` and task 19.1 was an
approximation that is lower than the real maximum. Clerk documents usernames of **4 to 64** characters (from Clerk's
docs as recalled when this was written; the page could not be fetched while writing it, so confirm it in the
dashboard under User & authentication > Username), which comfortably contains 7-51, so no code change is needed.
Things to confirm on the production instance before launch, because the failure is only visible when a gym admin
creates a user (the backend answers with a provisioning error):

1. The username maximum length shown in the dashboard is **at least 51** and the minimum is **at most 7**.
2. Already verified, nothing to confirm: dots are **not** accepted. Verified live on a Clerk dev instance, `POST /v1/users` answers 422
   `form_username_invalid_character` ("Username can only contain letters, numbers and - or _."). That is why the username
   rule has no dot and allows `-`; `_` stays the separator between gym code and username. If Clerk ever refuses a
   username that passes our rule, the API answers `422 USERNAME_REJECTED` instead of a 503.

Smoke test: onboard a gym with a 20-character code and create a member with a 30-character username.

## 6. Cloudflare R2 bucket

- Create a **private** bucket (no public access, no custom public domain). Media is read and written only through
  signed URLs the backend issues.
- **API token**: Object Read & Write scoped to **this bucket only** (not account-wide). Its access key id and secret
  are `S3_ACCESS_KEY` / `S3_SECRET_KEY`. The backend never creates buckets.
- **S3 settings** for the backend (`infra/.env.prod`): `S3_ENDPOINT=https://<ACCOUNT_ID>.r2.cloudflarestorage.com`,
  `S3_REGION=auto`, path-style addressing (`https://<ACCOUNT_ID>.r2.cloudflarestorage.com/<bucket>/<key>`), and the access key
  of the bucket-scoped API token above.
- **CORS** (bucket settings): the browser uploads (presigned `PUT`) and reads (presigned `GET`) directly from the Netlify
  origin, so the bucket must allow it. Add every extra origin (a custom domain, a preview that needs media) here too:

  ```json
  [
    {
      "AllowedOrigins": ["https://gym-master-app-sumaq.netlify.app"],
      "AllowedMethods": ["GET", "PUT", "HEAD"],
      "AllowedHeaders": ["Content-Type"],
      "ExposeHeaders": ["ETag"],
      "MaxAgeSeconds": 3600
    }
  ]
  ```

  The upload is a `PUT` of the file with its `Content-Type`; the Android app uploads through a plain HTTP client and
  needs no CORS.
- **Lifecycle**: add a rule that aborts incomplete multipart uploads after 1 day. The app also deletes announced
  uploads that never completed (`media.cleanup.*`), this covers anything the app cannot see.
- R2 data is not in the database backup: enable bucket versioning or periodic replication if the photos matter.
- The web CSP allows `https://*.r2.cloudflarestorage.com` for images, media and `connect-src`. If you serve R2 through a
  custom domain, add it to the CSP in `web/scripts/netlifyHeaders.mjs`.

### Import the exercise images (one-off operator task)

The 60 seeded global exercises get their step images (1 to 3 per exercise, shown as a carousel) from a command that runs
once against production. It is not part of a normal deploy: ship the release that carries the gallery first (the
`exercise_image` table and endpoints), then run this.

**1. Prepare the files.** One directory with the image files and a `manifest.json`. Each file must be PNG, JPEG or WebP,
at most 5 MB, and must really be that format (the command reads the first bytes, a renamed file is refused). WebP is
optional but recommended, it is about a third of the size of the PNG. With ImageMagick:

```bash
# from the exported PNGs: at most 1200 px on the long side, quality 82
for f in png/*.png; do magick "$f" -resize '1200x1200>' -quality 82 "webp/$(basename "${f%.png}").webp"; done
```

**2. Write `manifest.json`** in that directory. `en` is the English name of the exercise as the catalog has it (matched
ignoring case and surrounding spaces, and it must match exactly one active global exercise). `images` lists 1 to 3 file
names in step order: the first one is the thumbnail. File names are plain names in the same directory (no folders, and
symbolic links are refused, copy the real files). The manifest itself must be under 1 MB.

```json
{
  "exercises": [
    { "en": "Bench press", "images": ["bench-press-1.webp", "bench-press-2.webp", "bench-press-3.webp"] },
    { "en": "Barbell row", "images": ["barbell-row-1.webp", "barbell-row-2.webp"] }
  ]
}
```

**3. Run it from your machine.** The command starts the application, imports and exits, so it needs the same variables as
the production service: `DB_URL` of the Neon **direct** endpoint with `sslmode=require`, `DB_OWNER_*`, `DB_APP_PASSWORD`
and `DB_APP_PASSWORD_FORMAT=plaintext`, `S3_*` of the R2 bucket, and `CLERK_*`. The command itself switches off the cleanup
of unused media and the reconciler and takes a free HTTP port (these settings win over the env file), so it does not
clash with the running service. `DB_URL` must not embed credentials: any `@` or `password=` in it is refused before
anything starts. The user and password go in `DB_OWNER_USER` and `DB_OWNER_PASSWORD`. If the database cannot be reached
or rejects the login, the command stops with exit code 1 and "Could not connect to the database (SQLState …, cause …);
check DB_URL, DB_OWNER_USER and DB_OWNER_PASSWORD"; that is not a migrations problem. SQLState `28P01` means a wrong
password, class `08` a host or network problem. During the import Spring's startup logs are silenced so no connection
detail is printed; a failure shows only its exception class.

It **never migrates**. It only validates the migrations and stops with exit code 1 and a message ("The database has
pending or mismatched migrations; the import does not migrate") when production is not at exactly the schema of the code
you built. So build the image from the exact tag or commit production runs, not from whatever is on your branch:

```bash
git fetch --tags && git checkout <the tag or commit deployed in production>
git describe --tags --always          # must be the release the Render service shows as deployed
docker build -t gym-backend backend/
```

Run the dry run (3a) first: it is also the pre-check, because the migration validation happens on every start, before any
file is read. If it refuses with the migrations message, deploy the release first or rebuild from the right commit; do
not try to work around it.

Secrets hygiene: an env file passed with `--env-file` ends up in the container's environment, so anyone who can run
`docker inspect` on the machine, or read `/proc/<pid>/environ` of the process, can read it while it runs. Run it on a
machine only you use, put the file outside the repository with `chmod 600`, never commit it or paste it into a recorded
terminal, and delete it as soon as the import ends (`shred -u import.env`, or `rm` on a disk you trust). If the machine is
shared, or the file was ever copied elsewhere, rotate the database owner and app passwords and the R2 key afterwards.

```bash
# 3a. dry run: validates every file and name, uploads and writes nothing
docker run --rm --env-file /secure/path/import.env -v "$PWD/exercise-images:/import:ro" gym-backend \
  --import-exercise-images --dir=/import --dry-run
# 3b. the real run, once the dry run exits 0
docker run --rm --env-file /secure/path/import.env -v "$PWD/exercise-images:/import:ro" gym-backend \
  --import-exercise-images --dir=/import
```

The container runs as uid 10001: the mounted directory and files must be readable by it (`chmod -R a+rX`).

Output is one line per exercise, `WOULD_IMPORT|IMPORTED|SKIPPED|FAILED <exercise id> <English name>`, plus `problem: ...`
lines when the manifest is refused. It never prints URLs, keys or credentials. Exit code 0 means everything was imported,
skipped or planned. Exit code 1 means the manifest was refused (nothing was uploaded; fix every listed problem and rerun)
or an exercise failed.

- **Safe to rerun.** An exercise that already has images is `SKIPPED` (in a dry run too), so rerunning after a partial
  failure (a storage outage) only does what is missing. A failed exercise keeps no gallery; the files it had already
  uploaded are referenced by nothing and the normal media cleanup removes them after its grace period.
- **Replace wrong images:** fix the files and rerun with `--replace`; it swaps the whole gallery of every exercise in the
  manifest. The replaced images are removed by the cleanup after its grace period (24 h by default).
- **Check:** `GET /platform/exercises` as a superadmin and look at `images`, or open the exercise in the catalog.

**Rollback.** Nothing else changes, so rolling back means emptying the galleries; clients hide the carousel when there
are none. Run this as the migration owner (row level security hides these rows from the application role):

```sql
delete from exercise_image where exercise_id in (select id from exercise where gym_id is null);
```

The media rows stay until the cleanup reaps them (24 h after nothing references them) and their R2 objects go with them.
To roll back a single exercise instead, `PUT /platform/exercises/{id}/images` with `{"mediaIds":[]}` as a superadmin.

## 7. Content-Security-Policy and Clerk

The web CSP is generated at build time by `web/scripts/netlifyHeaders.mjs` (see section 4) into `dist/_headers`. It follows Clerk's CSP guidance as recalled when writing (not fetched): Clerk JS
loads from the Frontend API host (`script-src`, `connect-src`), Cloudflare Turnstile (`challenges.cloudflare.com`) may
load a script and a frame, avatars come from `img.clerk.com`, `worker-src blob:` is needed by Clerk JS and
`style-src 'unsafe-inline'` by its components, and `clerk-telemetry.com` receives usage telemetry. If the browser
console reports a CSP violation after switching the Clerk instance, check it against Clerk's current "CSP headers"
guide and adjust `buildCsp` in that script (it has a unit test: `npm test -- --run scripts`). The API host serves JSON only and gets
`default-src 'none'`.

## 8. Backups

The database is the only state on the VM (plus the Caddy certificates in the `caddy-data` volume, which can be
re-issued). One backup script serves the daily cron and the pre-upgrade backup. It writes to a temporary file, checks
that it is not empty, moves it into place and only then prunes dumps older than 14 days (`pre-upgrade-*` dumps are
never pruned). It uses `$POSTGRES_DB` from the database container, so it follows a non-default database name.

```bash
sudo install -d -m 700 /var/backups/gym
sudo tee /usr/local/sbin/gym-backup > /dev/null <<'SCRIPT'
#!/bin/bash
# Usage: gym-backup [prefix]   (default prefix: gym). Run as root.
set -euo pipefail
repo=/srv/gym-app            # adjust: path of the clone
dir=/var/backups/gym
name="${1:-gym}-$(date +%F-%H%M).dump"
tmp="$dir/.$name.tmp"
trap 'rm -f "$tmp"' EXIT
cd "$repo"
docker compose --env-file infra/.env.prod -f infra/compose.prod.yml exec -T postgres \
  sh -c 'pg_dump -U postgres -Fc "$POSTGRES_DB"' > "$tmp"
test -s "$tmp"
mv "$tmp" "$dir/$name"
find "$dir" -name 'gym-*.dump' -mtime +14 -delete
SCRIPT
sudo chmod 750 /usr/local/sbin/gym-backup
echo '15 3 * * * root /usr/local/sbin/gym-backup' | sudo tee /etc/cron.d/gym-backup > /dev/null
```

A failed or empty dump makes the script exit non-zero (cron mails it if mail is configured; check
`sudo /usr/local/sbin/gym-backup && ls -l /var/backups/gym` once by hand). Copy the dumps off the VM (for example
`rclone` to another R2 bucket) and test a restore regularly.

**Restore** into a fresh `postgres-data` volume (`up -d postgres` only; `init-roles.sh` creates the owner and the
database). A dump holds neither roles nor the `gym_app` role that V1 created, so create it first, then restore as the
superuser acting as the owner, so every object belongs to `gym_owner` (Flyway needs that, a restore that leaves
objects owned by `postgres` makes the next migration fail with "must be owner"):

```bash
c="docker compose --env-file infra/.env.prod -f infra/compose.prod.yml"
$c up -d postgres
$c exec -T postgres sh -c 'psql -U postgres -d "$POSTGRES_DB" -c "create role gym_app login nosuperuser nocreatedb nocreaterole noinherit nobypassrls"'
sudo cat /var/backups/gym/gym-YYYY-MM-DD-HHMM.dump | $c exec -T postgres \
  sh -c 'pg_restore -U postgres -d "$POSTGRES_DB" --role="$DB_OWNER_USER" --no-owner --exit-on-error'
$c up -d    # the backend sets the gym_app password again on start
```

`--role` runs the restore as `gym_owner` (ownership), `--no-owner` skips the dump's `ALTER OWNER`; the grants to
`gym_app` and the default privileges come back from the dump. The backend's `gym_app` password is set at start (the
role was just created without one); `gym_owner` itself comes from `init-roles.sh`. Run the restore on a spare VM or
volume first to prove the dumps work.

## 9. Upgrades and rollback

Upgrade. The backup runs first and the `&&` aborts the upgrade if it fails:

```bash
cd gym-app && git fetch --tags && git checkout <release-tag>
# migrations are forward-only: back up first, upgrade only if the backup succeeded
sudo /usr/local/sbin/gym-backup pre-upgrade \
  && docker compose --env-file infra/.env.prod -f infra/compose.prod.yml up -d --build \
  && docker compose --env-file infra/.env.prod -f infra/compose.prod.yml ps
```

Before an upgrade that carries a migration, run the check its constraint needs. For V15 (usernames without dots) no
`app_user` row may violate the new rule, or the migration aborts naming `app_user_username_format` (V15 is already
applied on a database that went through it; this is for any database still below it):

```sql
select id, gym_id, username from app_user
where username !~ '^[a-z0-9][a-z0-9-]{1,28}[a-z0-9]$';
```

It must return no rows. Rename or remove the ones it lists first (a rename also needs the matching Clerk user changed,
because the Clerk username is `{gymCode}_{username}`). Run it as the migration owner or as `SYSTEM`: row level security
hides other gyms' rows from a plain application session.

Lock note for constraint migrations: Flyway runs each file in one transaction, so an `ALTER TABLE ... ADD CONSTRAINT ... NOT VALID`
followed by `VALIDATE CONSTRAINT` in the same file holds the exclusive lock until the end. The comment in V15 that says
the split keeps the lock short is wrong in that respect (V15 is applied and its checksum must not change, so the
correction lives here and in `design.md`). On a large table use `-- flyway:executeInTransaction=false` or two migrations.

Rollback:

- **No migration in the release**: `git checkout <previous-tag>` and run the same `up -d --build`.
- **The release added migrations**: Flyway does not undo them. Stop the backend, restore the `pre-upgrade-*` dump into
  a fresh volume with the restore procedure above, check out the previous tag and start. Anything written since the
  upgrade is lost, so decide quickly and prefer a fix-forward release when the data matters.
- Caddy or compose changes only: revert the file and `up -d`.

Useful: `docker compose ... logs -f backend`, `docker compose ... restart backend`, `docker system df` (prune old images
with `docker image prune` after an upgrade).

## 10. Before launch and hardening backlog

HSTS is sent with `includeSubDomains` (and no `preload`) by the API (`infra/Caddyfile`) and the web (`web/netlify.toml`). Before launch, check that the apex domain and
every sibling subdomain (including `clerk.`, `accounts.` and any mail or admin host) serve HTTPS correctly: browsers
that saw the header refuse plain HTTP for all of them for a year. Drop `includeSubDomains` in `infra/Caddyfile` and `web/netlify.toml` if
some cannot.

Hardening backlog (not done in this change):

- Pin base images by digest (`postgres`, `caddy`, `eclipse-temurin`) and update them deliberately.
- Pin the GitHub Actions used by the workflows, `.github/workflows/e2e.yml` included, to commit SHAs instead of version tags.
- Container hardening: `cap_drop: [ALL]` (adding back only what Caddy needs), `read_only: true` with tmpfs for the
  backend, memory and CPU limits per service, and running Caddy as a non-root user.
